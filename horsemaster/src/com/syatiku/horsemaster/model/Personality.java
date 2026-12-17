package com.syatiku.horsemaster.model;

import java.util.EnumMap;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.configuration.ConfigurationSection;

/**
 * 性格8種。補正値は config から上書きされる（種類そのものは固定）。
 */
public enum Personality {

    /** 暴れ馬。 */
    WILD("暴れ馬"),
    /** おとなしい。 */
    CALM("おとなしい"),
    /** 身軽。 */
    NIMBLE("身軽"),
    /** 力持ち。 */
    STRONG("力持ち"),
    /** 負けず嫌い。 */
    COMPETITIVE("負けず嫌い"),
    /** 真面目。 */
    DILIGENT("真面目"),
    /** 食いしん坊。 */
    GLUTTON("食いしん坊"),
    /** 我慢強い。 */
    PATIENT("我慢強い");

    private final String displayName;

    // --- 補正値（既定は「補正なし」。config で上書き） ---
    private double dashSpeedMod = 1.0;
    private double maxSpeedMod = 1.0;
    private double gaugeRegenMod = 1.0;
    private double staminaCostMod = 1.0;
    private double healthMod = 1.0;
    private double jumpMod = 1.0;
    private double accelMod = 1.0;
    private double knockbackResist = 0.0;
    private double dashDurationMod = 1.0;
    private double dashFadeMod = 1.0;
    private int gaugeMaxPenalty = 0;
    private double xpAllMod = 1.0;
    private double xpMoveMod = 1.0;
    private double xpFeedMod = 1.0;
    private final EnumMap<StatType, Double> ivBias = new EnumMap<>(StatType.class);

    Personality(String displayName) {
        this.displayName = displayName;
    }

    /** 日本語表示名。 */
    public String displayName() {
        return displayName;
    }

    /** ダッシュ速度倍率（+0.40 部分に掛ける）。 */
    public double dashSpeedMod() {
        return dashSpeedMod;
    }

    /** 最高速度倍率。 */
    public double maxSpeedMod() {
        return maxSpeedMod;
    }

    /** ダッシュゲージ回復倍率。 */
    public double gaugeRegenMod() {
        return gaugeRegenMod;
    }

    /** スタミナ消費倍率。 */
    public double staminaCostMod() {
        return staminaCostMod;
    }

    /** 最大体力倍率。 */
    public double healthMod() {
        return healthMod;
    }

    /** ジャンプ力倍率。 */
    public double jumpMod() {
        return jumpMod;
    }

    /** 加速度倍率（rampTicks に逆数で作用）。 */
    public double accelMod() {
        return accelMod;
    }

    /** ノックバック耐性の設定値（0=なし）。 */
    public double knockbackResist() {
        return knockbackResist;
    }

    /** ダッシュ持続時間倍率。 */
    public double dashDurationMod() {
        return dashDurationMod;
    }

    /** ダッシュ減衰時間倍率。 */
    public double dashFadeMod() {
        return dashFadeMod;
    }

    /** ダッシュゲージ最大数のペナルティ（目盛単位）。 */
    public int gaugeMaxPenalty() {
        return gaugeMaxPenalty;
    }

    /** 全ソース共通の獲得経験値倍率。 */
    public double xpAllMod() {
        return xpAllMod;
    }

    /** 距離経験値の倍率。 */
    public double xpMoveMod() {
        return xpMoveMod;
    }

    /** 餌経験値の倍率。 */
    public double xpFeedMod() {
        return xpFeedMod;
    }

    /**
     * 個体値ロール時の偏り。
     *
     * @param stat 対象能力
     * @return -1.0〜+1.0。正なら高値寄り
     */
    public double ivBias(StatType stat) {
        return ivBias.getOrDefault(stat, 0.0);
    }

    /** 一様ランダムに1つ選ぶ。 */
    public static Personality random() {
        Personality[] all = values();
        return all[ThreadLocalRandom.current().nextInt(all.length)];
    }

    /**
     * config の {@code personalities} セクションから全性格の補正値を読み込む。
     * 未指定のキーは既定値のままになる。
     *
     * @param section personalities セクション（null 可）
     */
    public static void loadAll(ConfigurationSection section) {
        for (Personality p : values()) {
            p.resetToDefaults();
        }
        if (section == null) {
            return;
        }
        for (Personality p : values()) {
            ConfigurationSection s = section.getConfigurationSection(p.name());
            if (s != null) {
                p.load(s);
            }
        }
    }

    private void resetToDefaults() {
        dashSpeedMod = 1.0;
        maxSpeedMod = 1.0;
        gaugeRegenMod = 1.0;
        staminaCostMod = 1.0;
        healthMod = 1.0;
        jumpMod = 1.0;
        accelMod = 1.0;
        knockbackResist = 0.0;
        dashDurationMod = 1.0;
        dashFadeMod = 1.0;
        gaugeMaxPenalty = 0;
        xpAllMod = 1.0;
        xpMoveMod = 1.0;
        xpFeedMod = 1.0;
        ivBias.clear();
    }

    private void load(ConfigurationSection s) {
        dashSpeedMod = s.getDouble("dash-speed", dashSpeedMod);
        maxSpeedMod = s.getDouble("max-speed", maxSpeedMod);
        gaugeRegenMod = s.getDouble("gauge-regen", gaugeRegenMod);
        staminaCostMod = s.getDouble("stamina-cost", staminaCostMod);
        healthMod = s.getDouble("health", healthMod);
        jumpMod = s.getDouble("jump", jumpMod);
        accelMod = s.getDouble("accel", accelMod);
        knockbackResist = s.getDouble("knockback-resist", knockbackResist);
        dashDurationMod = s.getDouble("dash-duration", dashDurationMod);
        dashFadeMod = s.getDouble("dash-fade", dashFadeMod);
        gaugeMaxPenalty = s.getInt("gauge-max-penalty", gaugeMaxPenalty);
        xpAllMod = s.getDouble("xp-all", xpAllMod);
        xpMoveMod = s.getDouble("xp-move", xpMoveMod);
        xpFeedMod = s.getDouble("xp-feed", xpFeedMod);

        ConfigurationSection bias = s.getConfigurationSection("iv-bias");
        if (bias != null) {
            for (String key : bias.getKeys(false)) {
                StatType stat = StatType.byConfigKey(key);
                if (stat != null) {
                    ivBias.put(stat, Math.max(-1.0, Math.min(1.0, bias.getDouble(key))));
                }
            }
        }
    }

    /**
     * 名前から性格を引く（PDC 読み込み用）。
     *
     * @param name enum 名
     * @return 該当する性格。不明なら null
     */
    public static Personality byName(String name) {
        if (name == null) {
            return null;
        }
        for (Personality p : values()) {
            if (p.name().equals(name)) {
                return p;
            }
        }
        return null;
    }
}
