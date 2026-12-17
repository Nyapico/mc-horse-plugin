package com.syatiku.horsemaster.config;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;

import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;

/**
 * config.yml を型付きで保持する。読み込みはプラグイン起動時に1回だけ行う。
 */
public final class HorseConfig {

    /** 個体値のロール範囲。 */
    public record IvRange(double baseMin, double baseMax, double gainMin, double gainMax) {
    }

    private final EnumSet<EntityType> targetTypes = EnumSet.noneOf(EntityType.class);
    private final EnumMap<StatType, IvRange> ivRanges = new EnumMap<>(StatType.class);
    private final EnumMap<StatType, Double> caps = new EnumMap<>(StatType.class);
    private double maxSpeedAbsolute;

    private int maxLevel;
    private double xpBase;
    private double xpExponent;
    private double xpPerBlock;
    private double xpPerGoldenApple;

    private double ivSpread;
    private double personalityFather;
    private double personalityMother;

    private int dashGaugeMax;
    private double dashRegenSecondsPerUnit;
    private double dashIdleRegenMultiplier;
    private double dashSpeedBonus;
    private int dashDurationTicks;
    private int dashFadeTicks;
    private double dashStaminaCost;

    private double staminaRunThreshold;
    private double staminaRunDrainPerSecond;
    private double staminaIdleRegenPerSecond;
    private double staminaWalkRegenPerSecond;
    private double staminaCarrotRestore;
    private double staminaExhaustSpeedMultiplier;
    private double staminaExhaustRecoverThreshold;

    private double accelStartFactor;
    private int accelRampTicks;
    private double accelMoveThreshold;

    private boolean eggEnabled;
    private Material eggTriggerItem;
    private boolean eggRequireSneak;
    private boolean eggConsumeTrigger;
    private boolean eggRequireOwner;
    private boolean eggShowLore;

    private boolean townRideEnabled;
    private boolean townRideIncludeLlama;
    private boolean townRideAllowOwner;
    private boolean townRideAllowNation;
    private boolean townRideBypassPermission;
    private String townRideMessage;
    private long townRideMessageCooldownMillis;

    /**
     * config を読み込む。
     *
     * @param config FileConfiguration
     * @param logger 警告出力用
     */
    public void load(FileConfiguration config, Logger logger) {
        targetTypes.clear();
        List<String> types = config.getStringList("target-types");
        if (types.isEmpty()) {
            types = List.of("HORSE");
        }
        for (String raw : types) {
            try {
                targetTypes.add(EntityType.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                logger.warning("target-types に不明なエンティティ種別があります: " + raw);
            }
        }

        maxLevel = Math.max(1, config.getInt("level.max", 30));
        xpBase = config.getDouble("level.xp-base", 100.0);
        xpExponent = config.getDouble("level.xp-exponent", 1.5);
        xpPerBlock = config.getDouble("level.xp-per-block", 0.5);
        xpPerGoldenApple = config.getDouble("level.xp-per-golden-apple", 150.0);

        ivRanges.clear();
        for (StatType stat : StatType.values()) {
            ConfigurationSection s = config.getConfigurationSection("iv." + stat.configKey());
            if (s == null) {
                logger.warning("iv." + stat.configKey() + " が config にありません。既定値を使用します");
                ivRanges.put(stat, new IvRange(0.0, 1.0, 0.0, 0.1));
                continue;
            }
            double baseMin = s.getDouble("base-min");
            double baseMax = s.getDouble("base-max");
            double gainMin = s.getDouble("gain-min");
            double gainMax = s.getDouble("gain-max");
            if (baseMax < baseMin) {
                baseMax = baseMin;
            }
            if (gainMax < gainMin) {
                gainMax = gainMin;
            }
            ivRanges.put(stat, new IvRange(baseMin, baseMax, gainMin, gainMax));
        }

        caps.clear();
        for (StatType stat : StatType.values()) {
            caps.put(stat, config.getDouble("caps." + stat.configKey(), Double.MAX_VALUE));
        }
        // 成長上限（caps.speed）とは別物。騎乗中の最終速度だけをここで頭打ちにする
        maxSpeedAbsolute = config.getDouble("caps.max-speed-absolute", 0.7);

        ivSpread = config.getDouble("breeding.iv-spread", 0.15);
        personalityFather = config.getDouble("breeding.personality-father", 0.45);
        personalityMother = config.getDouble("breeding.personality-mother", 0.45);

        dashGaugeMax = config.getInt("dash.gauge-max", 5);
        dashRegenSecondsPerUnit = config.getDouble("dash.regen-seconds-per-unit", 4.0);
        dashIdleRegenMultiplier = config.getDouble("dash.idle-regen-multiplier", 2.5);
        dashSpeedBonus = config.getDouble("dash.speed-bonus", 0.40);
        dashDurationTicks = config.getInt("dash.duration-ticks", 50);
        dashFadeTicks = config.getInt("dash.fade-ticks", 10);
        dashStaminaCost = config.getDouble("dash.stamina-cost", 15.0);

        staminaRunThreshold = config.getDouble("stamina.run-threshold", 0.15);
        staminaRunDrainPerSecond = config.getDouble("stamina.run-drain-per-second", 0.1);
        staminaIdleRegenPerSecond = config.getDouble("stamina.idle-regen-per-second", 1.0);
        staminaWalkRegenPerSecond = config.getDouble("stamina.walk-regen-per-second", 0.5);
        staminaCarrotRestore = config.getDouble("stamina.carrot-restore", 30.0);
        staminaExhaustSpeedMultiplier = config.getDouble("stamina.exhaust-speed-multiplier", 0.7);
        staminaExhaustRecoverThreshold = config.getDouble("stamina.exhaust-recover-threshold", 20.0);

        accelStartFactor = config.getDouble("acceleration.start-factor", 0.6);
        accelRampTicks = Math.max(1, config.getInt("acceleration.ramp-ticks", 30));
        accelMoveThreshold = config.getDouble("acceleration.move-threshold", 0.05);

        eggEnabled = config.getBoolean("egg.enabled", true);
        String triggerRaw = config.getString("egg.trigger-item", "LEAD");
        Material trigger = triggerRaw == null ? null
                : Material.matchMaterial(triggerRaw.trim().toUpperCase(Locale.ROOT));
        if (trigger == null || trigger == Material.AIR) {
            logger.warning("egg.trigger-item に不明なアイテムがあります: " + triggerRaw + "（LEAD を使用します）");
            trigger = Material.LEAD;
        }
        eggTriggerItem = trigger;
        eggRequireSneak = config.getBoolean("egg.require-sneak", true);
        eggConsumeTrigger = config.getBoolean("egg.consume-trigger", true);
        eggRequireOwner = config.getBoolean("egg.require-owner", true);
        eggShowLore = config.getBoolean("egg.show-lore", true);

        townRideEnabled = config.getBoolean("town-ride.enabled", true);
        townRideIncludeLlama = config.getBoolean("town-ride.include-llama", false);
        townRideAllowOwner = config.getBoolean("town-ride.allow-owner", true);
        townRideAllowNation = config.getBoolean("town-ride.allow-nation", false);
        townRideBypassPermission = config.getBoolean("town-ride.bypass-permission", true);
        String msg = config.getString("town-ride.message", "この町の馬には町民しか乗れません。");
        townRideMessage = msg == null ? "" : msg;
        townRideMessageCooldownMillis = Math.max(0L,
                (long) (config.getDouble("town-ride.message-cooldown-seconds", 3.0) * 1000.0));

        Personality.loadAll(config.getConfigurationSection("personalities"));
    }

    /**
     * 管理対象の種別か判定する。種別判定はこの1関数に集約する。
     *
     * @param entity 対象エンティティ
     * @return 管理対象なら true
     */
    public boolean isTargetType(Entity entity) {
        return entity != null && targetTypes.contains(entity.getType());
    }

    /**
     * 個体値ロール範囲を取得する。
     *
     * @param stat 対象能力
     * @return ロール範囲
     */
    public IvRange ivRange(StatType stat) {
        return ivRanges.get(stat);
    }

    /**
     * 絶対上限を取得する。
     *
     * @param stat 対象能力
     * @return 上限値
     */
    public double cap(StatType stat) {
        return caps.getOrDefault(stat, Double.MAX_VALUE);
    }

    /** 騎乗中の毎tick計算における最終速度の絶対上限（成長上限 {@code caps.speed} とは別）。 */
    public double maxSpeedAbsolute() {
        return maxSpeedAbsolute;
    }

    /** レベル上限。 */
    public int maxLevel() {
        return maxLevel;
    }

    /** 必要経験値の係数。 */
    public double xpBase() {
        return xpBase;
    }

    /** 必要経験値の指数。 */
    public double xpExponent() {
        return xpExponent;
    }

    /** 1ブロック走行あたりの経験値。 */
    public double xpPerBlock() {
        return xpPerBlock;
    }

    /** 金のリンゴ1個あたりの経験値。 */
    public double xpPerGoldenApple() {
        return xpPerGoldenApple;
    }

    /**
     * 指定レベルから次のレベルに上がるために必要な経験値。
     *
     * @param level 現在レベル
     * @return 必要経験値
     */
    public double requiredXp(int level) {
        return xpBase * Math.pow(level, xpExponent);
    }

    /** 遺伝時の個体値の振れ幅。 */
    public double ivSpread() {
        return ivSpread;
    }

    /** 父の性格を継承する確率。 */
    public double personalityFather() {
        return personalityFather;
    }

    /** 母の性格を継承する確率。 */
    public double personalityMother() {
        return personalityMother;
    }

    /** ダッシュゲージ最大数（目盛）。 */
    public int dashGaugeMax() {
        return dashGaugeMax;
    }

    /** ゲージ1目盛の回復にかかる秒数。 */
    public double dashRegenSecondsPerUnit() {
        return dashRegenSecondsPerUnit;
    }

    /** 停止・歩行中のゲージ回復倍率。 */
    public double dashIdleRegenMultiplier() {
        return dashIdleRegenMultiplier;
    }

    /** ダッシュの速度上昇率。 */
    public double dashSpeedBonus() {
        return dashSpeedBonus;
    }

    /** ダッシュ持続tick。 */
    public int dashDurationTicks() {
        return dashDurationTicks;
    }

    /** ダッシュ減衰tick。 */
    public int dashFadeTicks() {
        return dashFadeTicks;
    }

    /** ダッシュ1回のスタミナ消費。 */
    public double dashStaminaCost() {
        return dashStaminaCost;
    }

    /** 「走行中」と判定する1tickあたりの水平移動量。 */
    public double staminaRunThreshold() {
        return staminaRunThreshold;
    }

    /** 走行中のスタミナ消費（毎秒）。 */
    public double staminaRunDrainPerSecond() {
        return staminaRunDrainPerSecond;
    }

    /** 停止中のスタミナ回復（毎秒）。 */
    public double staminaIdleRegenPerSecond() {
        return staminaIdleRegenPerSecond;
    }

    /** 歩行中のスタミナ回復（毎秒）。 */
    public double staminaWalkRegenPerSecond() {
        return staminaWalkRegenPerSecond;
    }

    /** ニンジン1個の回復量。 */
    public double staminaCarrotRestore() {
        return staminaCarrotRestore;
    }

    /** スタミナ枯渇時の速度倍率。 */
    public double staminaExhaustSpeedMultiplier() {
        return staminaExhaustSpeedMultiplier;
    }

    /** 枯渇解除の閾値。 */
    public double staminaExhaustRecoverThreshold() {
        return staminaExhaustRecoverThreshold;
    }

    /** 加速開始時の速度倍率。 */
    public double accelStartFactor() {
        return accelStartFactor;
    }

    /** 最高速に達するまでのtick数。 */
    public int accelRampTicks() {
        return accelRampTicks;
    }

    /** 「移動している」と判定する1tickあたりの水平移動量。 */
    public double accelMoveThreshold() {
        return accelMoveThreshold;
    }

    /** スポーンエッグ化を有効にするか。 */
    public boolean eggEnabled() {
        return eggEnabled;
    }

    /** スポーンエッグ化の起点になる手持ちアイテム。 */
    public Material eggTriggerItem() {
        return eggTriggerItem;
    }

    /** スニーク中のみ発動させるか（false だと通常のリード繋ぎができなくなる）。 */
    public boolean eggRequireSneak() {
        return eggRequireSneak;
    }

    /** 起点アイテムを1個消費するか。 */
    public boolean eggConsumeTrigger() {
        return eggConsumeTrigger;
    }

    /** 飼い主本人だけに限るか。 */
    public boolean eggRequireOwner() {
        return eggRequireOwner;
    }

    /** エッグに能力の説明文を付けるか。 */
    public boolean eggShowLore() {
        return eggShowLore;
    }

    /** 町の馬への騎乗制限を有効にするか。 */
    public boolean townRideEnabled() {
        return townRideEnabled;
    }

    /** ラマ（行商人のラマを含む）も騎乗制限の対象にするか。 */
    public boolean townRideIncludeLlama() {
        return townRideIncludeLlama;
    }

    /** 馬の飼い主本人は町民でなくても乗れるか。 */
    public boolean townRideAllowOwner() {
        return townRideAllowOwner;
    }

    /** 馬がいる町と同じ国の町民も乗れるか。 */
    public boolean townRideAllowNation() {
        return townRideAllowNation;
    }

    /** op / horsemaster.townride.bypass を素通しするか。 */
    public boolean townRideBypassPermission() {
        return townRideBypassPermission;
    }

    /** 騎乗を止めたときのメッセージ。空なら表示しない。 */
    public String townRideMessage() {
        return townRideMessage;
    }

    /** 同じ人へメッセージを出す最短間隔（ミリ秒）。 */
    public long townRideMessageCooldownMillis() {
        return townRideMessageCooldownMillis;
    }
}
