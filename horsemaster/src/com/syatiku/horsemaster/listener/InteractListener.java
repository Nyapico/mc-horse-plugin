package com.syatiku.horsemaster.listener;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;

import com.syatiku.horsemaster.command.HorseCommand;
import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.service.EggService;
import com.syatiku.horsemaster.service.GrowthService;
import com.syatiku.horsemaster.service.RideEngine;
import com.syatiku.horsemaster.service.RollService;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 馬への右クリック処理（設計書 §4.2 / §6.5 / §7.2）。
 *
 * <p>オフハンドでの重複発火を避けるためメインハンドのみ処理する。</p>
 */
public final class InteractListener implements Listener {

    /** ハサミでの繁殖不可化を確定させるまでの猶予（ミリ秒）。 */
    private static final long STERILIZE_CONFIRM_MS = 30_000L;

    /** ハサミ確認待ち: プレイヤー → (対象馬, 期限)。 */
    private final Map<UUID, SterilizePending> sterilizePending = new HashMap<>();

    private record SterilizePending(UUID horseId, long expiresAt) {
    }

    private final Plugin plugin;
    private final HorseConfig config;
    private final HorseDataStore store;
    private final RollService rollService;
    private final GrowthService growthService;
    private final RideEngine rideEngine;
    private final EggService eggService;

    /**
     * @param plugin 1tick 後の判定タスク登録に使う
     * @param config config
     * @param store PDC ストア
     * @param rollService ロール処理
     * @param growthService 成長処理
     * @param rideEngine 騎乗エンジン（騎乗中はこちらの HorseData が正）
     * @param eggService スポーンエッグ化
     */
    public InteractListener(Plugin plugin, HorseConfig config, HorseDataStore store,
            RollService rollService, GrowthService growthService, RideEngine rideEngine,
            EggService eggService) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
        this.rollService = rollService;
        this.growthService = growthService;
        this.rideEngine = rideEngine;
        this.eggService = eggService;
    }

    /**
     * スポーンエッグ化・ハサミでの繁殖不可化・金リンゴでの経験値付与・素手 info 表示・
     * レガシー馬の取り込みを処理する。
     *
     * @param event 右クリックイベント
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (!(event.getRightClicked() instanceof AbstractHorse horse)) {
            return;
        }
        if (!config.isTargetType(horse)) {
            return;
        }

        // レガシー馬（導入前からなついている個体）の取り込み
        if (!store.isManaged(horse)) {
            if (!horse.isTamed()) {
                return;
            }
            rollService.rollIfUnmanaged(horse);
        }

        // 騎乗中はセッションの HorseData が正。PDC から読み直すと二重管理になる
        RideEngine.RideSession session = rideEngine.sessionFor(horse);
        HorseData data;
        if (session != null) {
            data = session.data();
        } else {
            Optional<HorseData> loaded = store.load(horse);
            if (loaded.isEmpty()) {
                return;
            }
            data = loaded.get();
        }
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        Material type = hand.getType();

        if (config.eggEnabled() && type == config.eggTriggerItem()) {
            if (config.eggRequireSneak() && !player.isSneaking()) {
                // スニークしていないリードはバニラのリード繋ぎに任せる
                return;
            }
            // リード繋ぎが先に走らないようキャンセルしてから捕獲する
            event.setCancelled(true);
            eggService.capture(player, horse, data);
            return;
        }

        if (type == Material.SHEARS) {
            // バニラでは馬にハサミは効かない。取られていない右クリックをここで使う
            event.setCancelled(true);
            handleShears(player, horse);
            return;
        }

        if (type == Material.GOLDEN_APPLE) {
            // バニラの回復・繁殖モードを残すためイベントはキャンセルしない。
            // ただし満腹の馬などバニラが消費しなかった場合に XP だけ入ると無限に稼げてしまうので、
            // 1tick 後に手持ちが実際に減ったか確かめてから付与する
            if (player.getGameMode() == GameMode.CREATIVE) {
                // クリエイティブはバニラが個数を減らさないため、判定できない。無条件で付与する
                awardGoldenApple(horse);
            } else {
                scheduleGoldenAppleCheck(player, horse,
                        player.getInventory().getHeldItemSlot(), hand.getAmount());
            }
            return;
        }

        if (type == Material.CARROT) {
            // バニラでは通常のニンジンは馬の餌ではないが、念のためキャンセルする
            event.setCancelled(true);
            handleCarrot(player, horse, data, hand, session != null);
            return;
        }

        if (type == Material.AIR && player.isSneaking()) {
            // 誤って騎乗しないようキャンセルしたうえで info を表示
            event.setCancelled(true);
            HorseCommand.sendInfo(player, data, config, store.isSterile(horse));
        }
    }

    /**
     * 飼い主がハサミを使った馬を繁殖不可にする。
     *
     * <p>売った馬を買い手に増やされないための機能。<b>取り消せない</b>ので、
     * /horse reroll と同じく2回で確定させる（30秒以内）。</p>
     */
    private void handleShears(Player player, AbstractHorse horse) {
        if (store.isSterile(horse)) {
            player.sendMessage(Component.text("この馬はすでに繁殖できません。", NamedTextColor.YELLOW));
            return;
        }
        if (!isOwner(player, horse)) {
            player.sendMessage(Component.text("この馬の飼い主ではありません。", NamedTextColor.RED));
            return;
        }

        long now = System.currentTimeMillis();
        SterilizePending pending = sterilizePending.get(player.getUniqueId());
        if (pending == null || !pending.horseId().equals(horse.getUniqueId()) || pending.expiresAt() < now) {
            sterilizePending.put(player.getUniqueId(),
                    new SterilizePending(horse.getUniqueId(), now + STERILIZE_CONFIRM_MS));
            player.sendMessage(Component.text("この馬を繁殖できないようにします。元には戻せません。",
                    NamedTextColor.YELLOW));
            player.sendMessage(Component.text("確定するには30秒以内にもう一度ハサミで右クリックしてください。",
                    NamedTextColor.YELLOW));
            return;
        }

        sterilizePending.remove(player.getUniqueId());
        store.setSterile(horse);
        horse.getWorld().playSound(horse.getLocation(), Sound.ENTITY_SHEEP_SHEAR, 1.0f, 1.0f);
        player.sendMessage(Component.text("この馬は繁殖できなくなりました。", NamedTextColor.GREEN));
    }

    /** 実行者が飼い主本人かどうか。飼い主が居ない馬は誰でも不可。 */
    private boolean isOwner(Player player, AbstractHorse horse) {
        UUID owner = horse.getOwnerUniqueId();
        return owner != null && owner.equals(player.getUniqueId());
    }

    /**
     * 1tick 後に金リンゴが減っているか確かめ、減っていた場合だけ経験値を与える。
     * バニラが消費しなかったケース（満腹の馬など）での無限稼ぎを防ぐ。
     *
     * <p>「メインハンド」ではなくイベント時点の<b>ホットバースロット番号</b>を控えて同じスロットを見る。
     * 1tick 以内に持ち替えるだけで「型が変わった＝消費」と誤判定され、消費なしで XP を稼げてしまうため。
     * ちょうど1減った場合（または元が1個で空になった場合）だけ消費とみなし、
     * それ以外（別アイテムに変わった・複数減った等）は取りこぼし側に倒して付与しない。</p>
     */
    private void scheduleGoldenAppleCheck(Player player, AbstractHorse horse, int slot, int amountBefore) {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!horse.isValid() || horse.isDead()) {
                    return;
                }
                ItemStack now = player.getInventory().getItem(slot);
                boolean consumed;
                if (now == null || now.getType() == Material.AIR) {
                    // 最後の1個を食べ切った場合のみ消費
                    consumed = amountBefore == 1;
                } else if (now.getType() == Material.GOLDEN_APPLE) {
                    consumed = now.getAmount() == amountBefore - 1;
                } else {
                    // 別アイテムに置き換わっている＝消費の証拠にならない
                    consumed = false;
                }
                if (consumed) {
                    awardGoldenApple(horse);
                }
            }
        }.runTask(plugin);
    }

    /** 金リンゴぶんの経験値を与える。データは呼び出し時点で解決し直す。 */
    private void awardGoldenApple(AbstractHorse horse) {
        // 騎乗中はセッションの HorseData が正。PDC への書き戻しは降車時にまとめるため persist=false
        RideEngine.RideSession session = rideEngine.sessionFor(horse);
        HorseData data;
        if (session != null) {
            data = session.data();
        } else {
            Optional<HorseData> loaded = store.load(horse);
            if (loaded.isEmpty()) {
                return;
            }
            data = loaded.get();
        }
        int gained = growthService.addXp(horse, data, config.xpPerGoldenApple(),
                GrowthService.XpSource.FEED, session == null);
        if (session != null && gained > 0) {
            session.holdActionBar(RideEngine.LEVEL_UP_HOLD_TICKS);
        }
    }

    /** ニンジンでスタミナを即時回復する（設計書 §6.5）。 */
    private void handleCarrot(Player player, AbstractHorse horse, HorseData data,
            ItemStack hand, boolean mounted) {
        double max = data.current(StatType.STAMINA_MAX);
        if (data.stamina() >= max - 1.0e-6) {
            player.sendMessage(Component.text("この馬のスタミナは満タンです。", NamedTextColor.YELLOW));
            return;
        }
        data.stamina(data.stamina() + config.staminaCarrotRestore());
        if (player.getGameMode() != GameMode.CREATIVE) {
            hand.setAmount(hand.getAmount() - 1);
        }
        horse.getWorld().playSound(horse.getLocation(), Sound.ENTITY_HORSE_EAT, 1.0f, 1.0f);
        player.sendActionBar(Component.text("スタミナ回復: "
                + String.format(Locale.ROOT, "%.1f", data.stamina())
                + " / " + String.format(Locale.ROOT, "%.1f", max), NamedTextColor.GREEN));
        if (!mounted) {
            // 騎乗中はセッションが正なので、降車時にまとめて flush される
            store.save(horse, data);
        }
    }
}
