package com.syatiku.horsemaster.model;

/**
 * 個体値・現在能力を持つ4つの能力。
 */
public enum StatType {

    /** 最大体力（Attribute.MAX_HEALTH）。 */
    HEALTH("health", "hp", "体力"),
    /** 移動速度（Attribute.MOVEMENT_SPEED）。 */
    SPEED("speed", "speed", "速度"),
    /** ジャンプ力（Attribute.JUMP_STRENGTH）。 */
    JUMP("jump", "jump", "ジャンプ"),
    /** 最大スタミナ（プラグイン独自）。 */
    STAMINA_MAX("stamina", "stam", "スタミナ");

    private final String configKey;
    private final String pdcSuffix;
    private final String displayName;

    StatType(String configKey, String pdcSuffix, String displayName) {
        this.configKey = configKey;
        this.pdcSuffix = pdcSuffix;
        this.displayName = displayName;
    }

    /** config の {@code iv.<key>} / {@code caps.<key>} に使うキー。 */
    public String configKey() {
        return configKey;
    }

    /** PDC キーの接尾辞（{@code iv_base_<suffix>} など）。 */
    public String pdcSuffix() {
        return pdcSuffix;
    }

    /** 日本語表示名。 */
    public String displayName() {
        return displayName;
    }

    /**
     * config キー（health/speed/jump/stamina）から StatType を引く。
     *
     * @param key キー（大文字小文字は無視）
     * @return 該当する StatType。無ければ null
     */
    public static StatType byConfigKey(String key) {
        if (key == null) {
            return null;
        }
        for (StatType t : values()) {
            if (t.configKey.equalsIgnoreCase(key)) {
                return t;
            }
        }
        return null;
    }
}
