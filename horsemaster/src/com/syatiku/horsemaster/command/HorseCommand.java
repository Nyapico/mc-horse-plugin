package com.syatiku.horsemaster.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.service.GrowthService;
import com.syatiku.horsemaster.service.RankUtil;
import com.syatiku.horsemaster.service.RideEngine;
import com.syatiku.horsemaster.service.RollService;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * {@code /horse} コマンド。info / debug / set / reroll をサポートする（設計書 §7.2）。
 */
public final class HorseCommand implements CommandExecutor, TabCompleter {

    /** 管理者向けサブコマンドの権限。 */
    public static final String PERM_ADMIN = "horsemaster.admin";
    /** info の権限。 */
    public static final String PERM_INFO = "horsemaster.info";

    /** 視線先の馬を探す距離（ブロック）。 */
    private static final int TARGET_RANGE = 5;
    /** reroll 確認の有効時間（ミリ秒）。 */
    private static final long REROLL_CONFIRM_MS = 30_000L;

    private final HorseConfig config;
    private final HorseDataStore store;
    private final RollService rollService;
    private final GrowthService growthService;
    private final RideEngine rideEngine;

    /** reroll の確認待ち: プレイヤー → (対象馬, 期限)。 */
    private final Map<UUID, RerollPending> rerollPending = new HashMap<>();

    private record RerollPending(UUID horseId, long expiresAt) {
    }

    /**
     * @param config config
     * @param store PDC ストア
     * @param rollService ロール処理
     * @param growthService 成長・属性反映
     * @param rideEngine 騎乗エンジン（騎乗中はこちらの HorseData が正）
     */
    public HorseCommand(HorseConfig config, HorseDataStore store,
            RollService rollService, GrowthService growthService, RideEngine rideEngine) {
        this.config = config;
        this.store = store;
        this.rollService = rollService;
        this.growthService = growthService;
        this.rideEngine = rideEngine;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("このコマンドはプレイヤーのみ実行できます。", NamedTextColor.RED));
            return true;
        }
        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "info" -> handleInfo(player);
            case "debug" -> handleDebug(player);
            case "set" -> handleSet(player, label, args);
            case "reroll" -> handleReroll(player);
            case "fertile" -> handleFertile(player);
            default -> sendUsage(sender, label);
        }
        return true;
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("使い方:", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("  /" + label + " info", NamedTextColor.GRAY));
        if (sender.hasPermission(PERM_ADMIN)) {
            sender.sendMessage(Component.text("  /" + label + " debug", NamedTextColor.GRAY));
            sender.sendMessage(Component.text("  /" + label
                    + " set <level|xp|stat.health|stat.speed|stat.jump|stat.stamina|personality> <値>",
                    NamedTextColor.GRAY));
            sender.sendMessage(Component.text("  /" + label + " reroll", NamedTextColor.GRAY));
            sender.sendMessage(Component.text("  /" + label + " fertile - ハサミでの繁殖不可を解除",
                    NamedTextColor.GRAY));
        }
    }

    // --- サブコマンド ---

    private void handleInfo(Player player) {
        if (!player.hasPermission(PERM_INFO)) {
            player.sendMessage(Component.text("権限がありません。", NamedTextColor.RED));
            return;
        }
        Resolved resolved = resolve(player);
        if (resolved == null) {
            return;
        }
        sendInfo(player, resolved.data(), config, store.isSterile(resolved.horse()));
    }

    /**
     * ハサミで付いた繁殖不可の印を消す（OP のみ）。誤ってハサミを使った馬の救済用。
     */
    private void handleFertile(Player player) {
        if (!requireAdmin(player)) {
            return;
        }
        Resolved resolved = resolve(player);
        if (resolved == null) {
            return;
        }
        if (!store.clearSterile(resolved.horse())) {
            player.sendMessage(Component.text("この馬は繁殖不可になっていません。", NamedTextColor.YELLOW));
            return;
        }
        player.sendMessage(Component.text("繁殖不可を解除しました。", NamedTextColor.GREEN));
    }

    private void handleDebug(Player player) {
        if (!requireAdmin(player)) {
            return;
        }
        Resolved resolved = resolve(player);
        if (resolved == null) {
            return;
        }
        HorseData d = resolved.data();
        player.sendMessage(Component.text("=== HorseMaster debug ===", NamedTextColor.GOLD));
        player.sendMessage(Component.text("uuid: " + resolved.horse().getUniqueId(), NamedTextColor.DARK_GRAY));
        player.sendMessage(Component.text("level=" + d.level() + " xp=" + fmt(d.xp())
                + " / required=" + fmt(config.requiredXp(d.level())), NamedTextColor.GRAY));
        player.sendMessage(Component.text("personality=" + d.personality().name()
                + " (" + d.personality().displayName() + ")", NamedTextColor.GRAY));
        for (StatType stat : StatType.values()) {
            player.sendMessage(Component.text("  " + stat.configKey()
                    + " base=" + fmt(d.baseIv(stat))
                    + " gain=" + fmt(d.gainIv(stat))
                    + " cur=" + fmt(d.current(stat))
                    + " cap=" + fmt(config.cap(stat))
                    + " rank=" + RankUtil.rank(config, d, stat), NamedTextColor.GRAY));
        }
        player.sendMessage(Component.text("stamina=" + fmt(d.stamina())
                + "/" + fmt(d.current(StatType.STAMINA_MAX))
                + " distance=" + fmt(d.totalDistance()), NamedTextColor.GRAY));
    }

    private void handleSet(Player player, String label, String[] args) {
        if (!requireAdmin(player)) {
            return;
        }
        if (args.length < 3) {
            player.sendMessage(Component.text("使い方: /" + label + " set <項目> <値>", NamedTextColor.RED));
            return;
        }
        Resolved resolved = resolve(player);
        if (resolved == null) {
            return;
        }
        AbstractHorse horse = resolved.horse();
        HorseData data = resolved.data();
        String key = args[1].toLowerCase(Locale.ROOT);
        String value = args[2];

        if (key.equals("personality")) {
            Personality p = Personality.byName(value.toUpperCase(Locale.ROOT));
            if (p == null) {
                player.sendMessage(Component.text("不明な性格: " + value, NamedTextColor.RED));
                return;
            }
            data.personality(p);
        } else if (key.equals("level")) {
            Integer level = parseInt(player, value);
            if (level == null) {
                return;
            }
            data.level(Math.min(config.maxLevel(), Math.max(1, level)));
            data.xp(0.0);
            // テスト用途なので ±10% の履歴は捨て、base + gain×(Lv-1) で現在能力を作り直す
            for (StatType stat : StatType.values()) {
                double grown = data.baseIv(stat) + data.gainIv(stat) * (data.level() - 1);
                data.current(stat, Math.min(grown, config.cap(stat)));
            }
            data.stamina(data.stamina());
        } else if (key.equals("xp")) {
            Double xp = parseDouble(player, value);
            if (xp == null) {
                return;
            }
            data.xp(xp);
        } else if (key.startsWith("stat.")) {
            StatType stat = StatType.byConfigKey(key.substring("stat.".length()));
            if (stat == null) {
                player.sendMessage(Component.text("不明な能力: " + key, NamedTextColor.RED));
                return;
            }
            Double v = parseDouble(player, value);
            if (v == null) {
                return;
            }
            data.current(stat, Math.max(0.0, Math.min(v, config.cap(stat))));
            if (stat == StatType.STAMINA_MAX) {
                data.stamina(data.stamina());
            }
        } else {
            player.sendMessage(Component.text("不明な項目: " + key, NamedTextColor.RED));
            return;
        }

        growthService.applyAttributes(horse, data);
        store.save(horse, data);
        // 性格変更でゲージ上限が変わるので、騎乗中ならセッションを作り直す
        if (key.equals("personality")) {
            rideEngine.refresh(horse);
        }
        player.sendMessage(Component.text(key + " を " + value + " に設定しました。", NamedTextColor.GREEN));
    }

    private void handleReroll(Player player) {
        if (!requireAdmin(player)) {
            return;
        }
        Resolved resolved = resolve(player);
        if (resolved == null) {
            return;
        }
        AbstractHorse horse = resolved.horse();
        long now = System.currentTimeMillis();
        RerollPending pending = rerollPending.get(player.getUniqueId());
        if (pending == null || !pending.horseId().equals(horse.getUniqueId()) || pending.expiresAt() < now) {
            rerollPending.put(player.getUniqueId(),
                    new RerollPending(horse.getUniqueId(), now + REROLL_CONFIRM_MS));
            player.sendMessage(Component.text("この馬の個体値・性格を振り直します。", NamedTextColor.YELLOW));
            player.sendMessage(Component.text("確定するにはもう一度 /horse reroll を実行してください（30秒以内）。",
                    NamedTextColor.YELLOW));
            return;
        }
        rerollPending.remove(player.getUniqueId());
        HorseData rolled = rollService.forceRollWild(horse);
        // 騎乗中なら古いセッションが降車時に上書きしてしまうので作り直す
        rideEngine.refresh(horse);
        player.sendMessage(Component.text("振り直しました。", NamedTextColor.GREEN));
        // reroll は個体値・性格だけを振り直す。繁殖不可の印はそのまま残る
        sendInfo(player, rolled, config, store.isSterile(horse));
    }

    // --- 表示 ---

    /**
     * 一般プレイヤー向けの情報表示（素手右クリックからも呼ばれる）。
     *
     * @param sender 送信先
     * @param d データ
     * @param config config
     * @param sterile ハサミで繁殖不可にされた個体なら true
     */
    public static void sendInfo(CommandSender sender, HorseData d, HorseConfig config, boolean sterile) {
        sender.sendMessage(Component.text("=== この馬 ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("Lv." + d.level() + "  性格: " + d.personality().displayName(),
                NamedTextColor.YELLOW));
        if (d.level() < config.maxLevel()) {
            sender.sendMessage(Component.text("次のレベルまで: " + fmt(d.xp())
                    + " / " + fmt(config.requiredXp(d.level())), NamedTextColor.GRAY));
        } else {
            sender.sendMessage(Component.text("レベル上限に到達しています。", NamedTextColor.GRAY));
        }
        for (StatType stat : StatType.values()) {
            sender.sendMessage(Component.text("  " + stat.displayName() + ": " + fmt(d.current(stat))
                    + "  [" + RankUtil.rank(config, d, stat) + "]", NamedTextColor.AQUA));
        }
        sender.sendMessage(Component.text("スタミナ: " + fmt(d.stamina())
                + " / " + fmt(d.current(StatType.STAMINA_MAX)), NamedTextColor.GREEN));
        if (sterile) {
            // 買い手が繁殖できると思って買わないよう、必ず出す
            sender.sendMessage(Component.text("繁殖: 不可（ハサミ済み）", NamedTextColor.RED));
        }
    }

    // --- 対象解決 ---

    private record Resolved(AbstractHorse horse, HorseData data) {
    }

    /**
     * 騎乗中の馬 → 視線先5m以内の馬 の順で対象を解決する。
     * 見つからない／未管理の場合はメッセージを出して null を返す。
     */
    private Resolved resolve(Player player) {
        AbstractHorse horse = null;
        Entity vehicle = player.getVehicle();
        if (vehicle instanceof AbstractHorse mounted && config.isTargetType(mounted)) {
            horse = mounted;
        } else {
            Entity target = player.getTargetEntity(TARGET_RANGE);
            if (target instanceof AbstractHorse looked && config.isTargetType(looked)) {
                horse = looked;
            }
        }
        if (horse == null) {
            player.sendMessage(Component.text("対象の馬が見つかりません（騎乗するか、5m以内で馬を見てください）。",
                    NamedTextColor.RED));
            return null;
        }
        // 騎乗中はセッションの HorseData が正（PDC から読み直すと降車時に上書きされる）
        RideEngine.RideSession session = rideEngine.sessionFor(horse);
        if (session != null) {
            return new Resolved(horse, session.data());
        }
        Optional<HorseData> data = store.load(horse);
        if (data.isEmpty()) {
            player.sendMessage(Component.text("この馬はまだ管理対象ではありません（なつかせるか、右クリックしてください）。",
                    NamedTextColor.RED));
            return null;
        }
        return new Resolved(horse, data.get());
    }

    // --- 補助 ---

    private boolean requireAdmin(Player player) {
        if (!player.hasPermission(PERM_ADMIN)) {
            player.sendMessage(Component.text("権限がありません。", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private Integer parseInt(Player player, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            player.sendMessage(Component.text("整数を指定してください: " + value, NamedTextColor.RED));
            return null;
        }
    }

    private Double parseDouble(Player player, String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            player.sendMessage(Component.text("数値を指定してください: " + value, NamedTextColor.RED));
            return null;
        }
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("info");
            if (sender.hasPermission(PERM_ADMIN)) {
                out.add("debug");
                out.add("set");
                out.add("reroll");
                out.add("fertile");
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("set") && sender.hasPermission(PERM_ADMIN)) {
            out.add("level");
            out.add("xp");
            out.add("personality");
            for (StatType stat : StatType.values()) {
                out.add("stat." + stat.configKey());
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("set")
                && args[1].equalsIgnoreCase("personality") && sender.hasPermission(PERM_ADMIN)) {
            for (Personality p : Personality.values()) {
                out.add(p.name());
            }
        }
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}
