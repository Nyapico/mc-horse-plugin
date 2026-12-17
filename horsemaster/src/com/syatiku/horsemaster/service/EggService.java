package com.syatiku.horsemaster.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.EntitySnapshot;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SpawnEggMeta;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * 馬をスポーンエッグ化する。
 *
 * <p>データの引き継ぎは {@link AbstractHorse#createSnapshot()} が作る NBT スナップショットを
 * そのままスポーンエッグへ入れることで行う。個体値・レベル・性格などの PDC だけでなく、
 * 毛色・模様・鞍・馬鎧・チェストの中身・名前・年齢・なつき度・飼い主まで丸ごと乗る。
 * 復元処理は不要で、バニラがエッグ使用時に NBT を適用する。</p>
 *
 * <p>スナップショットはエンティティの PDC を写し取るだけなので、<b>取る前に必ず
 * {@link HorseDataStore#save} で PDC を最新化する</b>こと。騎乗中は RideEngine 側の
 * HorseData が正で PDC が古いため、そもそも捕獲を拒否する。</p>
 */
public final class EggService {

    /** 捕獲の権限。 */
    public static final String PERM_EGG = "horsemaster.egg";
    /** 飼い主チェックを無視する権限。 */
    public static final String PERM_EGG_BYPASS = "horsemaster.egg.bypass";

    private final HorseConfig config;
    private final HorseDataStore store;
    private final RideEngine rideEngine;
    private final Logger logger;

    /**
     * @param config config
     * @param store PDC ストア（スナップショット取得前の flush に使う）
     * @param rideEngine 騎乗エンジン（騎乗セッション中かどうかの判定に使う）
     * @param logger 警告出力用
     */
    public EggService(HorseConfig config, HorseDataStore store, RideEngine rideEngine, Logger logger) {
        this.config = config;
        this.store = store;
        this.rideEngine = rideEngine;
        this.logger = logger;
    }

    /**
     * 馬をスポーンエッグ化して実行者に渡す。失敗した場合は理由を実行者へ送る。
     *
     * @param player 実行者
     * @param horse 対象の馬
     * @param data 対象の馬のデータ（PDC 由来のもの）
     * @return 捕獲できたら true
     */
    public boolean capture(Player player, AbstractHorse horse, HorseData data) {
        if (!config.eggEnabled()) {
            return false;
        }
        if (!horse.isValid() || horse.isDead()) {
            // 同一tick内に右クリックが2回届くと、既に remove() 済みの馬から
            // もう1個エッグが出て複製になる。remove() は即座に無効化されるのでここで弾ける
            return false;
        }
        if (!player.hasPermission(PERM_EGG)) {
            deny(player, "スポーンエッグ化の権限がありません。");
            return false;
        }
        if (!horse.isTamed()) {
            deny(player, "なついていない馬はスポーンエッグにできません。");
            return false;
        }
        if (config.eggRequireOwner() && !isOwner(player, horse) && !player.hasPermission(PERM_EGG_BYPASS)) {
            deny(player, "この馬の飼い主ではありません。");
            return false;
        }
        if (!horse.getPassengers().isEmpty()) {
            deny(player, "誰かが乗っている馬はスポーンエッグにできません。");
            return false;
        }
        if (rideEngine.sessionFor(horse) != null) {
            // 騎乗中は RideEngine の HorseData が正で PDC が古い。
            // このまま写すとレベル・スタミナが巻き戻るので拒否する
            deny(player, "騎乗中の馬はスポーンエッグにできません。降りてからやり直してください。");
            return false;
        }

        Material eggType = eggMaterial(horse);
        if (eggType == null) {
            deny(player, "この種類の馬に対応するスポーンエッグがありません。");
            logger.warning(horse.getType().name() + " に対応するスポーンエッグが見つかりません");
            return false;
        }

        // スナップショットは PDC を写し取るだけなので、先に書き戻して最新化する
        store.save(horse, data);
        if (horse.isLeashed()) {
            // 繋がれたまま消すと保持者への参照が残る。明示的に外す（リードは足元に落ちる）
            horse.setLeashHolder(null);
        }

        EntitySnapshot snapshot = horse.createSnapshot();
        if (snapshot == null) {
            deny(player, "この馬のデータを取得できませんでした。");
            logger.warning("createSnapshot() が null を返しました (entity=" + horse.getUniqueId() + ")");
            return false;
        }

        ItemStack egg = new ItemStack(eggType);
        if (!(egg.getItemMeta() instanceof SpawnEggMeta meta)) {
            deny(player, "スポーンエッグを作成できませんでした。");
            logger.warning(eggType.name() + " の ItemMeta が SpawnEggMeta ではありません");
            return false;
        }
        meta.setSpawnedEntity(snapshot);
        meta.displayName(buildName(horse, data));
        if (config.eggShowLore()) {
            meta.lore(buildLore(horse, data));
        }
        egg.setItemMeta(meta);

        // ここから先は失敗しない。馬を消す前に消費を済ませる
        if (config.eggConsumeTrigger() && player.getGameMode() != GameMode.CREATIVE) {
            ItemStack hand = player.getInventory().getItemInMainHand();
            hand.setAmount(hand.getAmount() - 1);
        }
        horse.remove();

        Map<Integer, ItemStack> leftover = player.getInventory().addItem(egg);
        if (!leftover.isEmpty()) {
            for (ItemStack rest : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), rest);
            }
            player.sendMessage(Component.text("インベントリが満杯のため足元に落としました。", NamedTextColor.YELLOW));
        }
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_HORSE_SADDLE, 1.0f, 1.2f);
        player.sendMessage(Component.text("馬をスポーンエッグにしました。", NamedTextColor.GREEN));
        return true;
    }

    // --- 内部 ---

    /** 馬の種別に対応するスポーンエッグの Material。対応が無ければ null。 */
    private Material eggMaterial(AbstractHorse horse) {
        Material material = Material.matchMaterial(horse.getType().name() + "_SPAWN_EGG");
        return material != null && material.name().endsWith("_SPAWN_EGG") ? material : null;
    }

    /** 実行者が飼い主本人かどうか。 */
    private boolean isOwner(Player player, AbstractHorse horse) {
        UUID owner = horse.getOwnerUniqueId();
        return owner != null && owner.equals(player.getUniqueId());
    }

    /** アイテム名。馬に名前が付いていればそれを、無ければ「育成馬」を使う。 */
    private Component buildName(AbstractHorse horse, HorseData data) {
        Component custom = horse.customName();
        String label = custom == null ? "育成馬" : PlainTextComponentSerializer.plainText().serialize(custom);
        return Component.text(label + "（Lv." + data.level()
                + " / " + data.personality().displayName() + "）", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false);
    }

    /**
     * 説明文を組み立てる。
     *
     * <p>載せるのは {@code /horse info} が誰にでも見せている範囲だけ。個体値の生値
     * （base / gain）と走行距離は {@code /horse debug} 側なので出さない。
     * データ自体はスナップショットに入っているので、召喚すれば元の値が戻る。</p>
     */
    private List<Component> buildLore(AbstractHorse horse, HorseData data) {
        List<Component> lore = new ArrayList<>();
        for (StatType stat : StatType.values()) {
            lore.add(line(stat.displayName() + ": " + fmt(data.current(stat))
                    + "  [" + RankUtil.rank(config, data, stat) + "]", NamedTextColor.AQUA));
        }
        lore.add(line("スタミナ残: " + fmt(data.stamina())
                + " / " + fmt(data.current(StatType.STAMINA_MAX)), NamedTextColor.GREEN));
        lore.add(line("飼い主: " + ownerName(horse), NamedTextColor.GRAY));
        return lore;
    }

    /** 飼い主の表示名。取得できなければ「不明」。 */
    private String ownerName(AbstractHorse horse) {
        AnimalTamer owner = horse.getOwner();
        if (owner == null || owner.getName() == null) {
            return "不明";
        }
        return owner.getName();
    }

    /** lore の既定のイタリックを消した1行。 */
    private static Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    /** /horse info と同じ桁数に揃える。 */
    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static void deny(Player player, String message) {
        player.sendMessage(Component.text(message, NamedTextColor.RED));
    }
}
