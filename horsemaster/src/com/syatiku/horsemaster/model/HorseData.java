package com.syatiku.horsemaster.model;

import java.util.EnumMap;

/**
 * 馬1頭分のデータのメモリ表現。PDC との相互変換は HorseDataStore が行う。
 *
 * <p>current（現在能力）は保存値を正とする。base+Σgain の再計算では
 * レベルアップ毎の ±10% の振れを復元できないため。</p>
 */
public final class HorseData {

    private int level = 1;
    private double xp;
    private Personality personality = Personality.WILD;

    private final EnumMap<StatType, Double> baseIv = new EnumMap<>(StatType.class);
    private final EnumMap<StatType, Double> gainIv = new EnumMap<>(StatType.class);
    private final EnumMap<StatType, Double> current = new EnumMap<>(StatType.class);

    private double stamina;
    private double totalDistance;

    /** 現在レベル。 */
    public int level() {
        return level;
    }

    /**
     * レベルを設定する。
     *
     * @param level 1以上
     */
    public void level(int level) {
        this.level = Math.max(1, level);
    }

    /** 現在レベル内の蓄積経験値。 */
    public double xp() {
        return xp;
    }

    /**
     * 経験値を設定する。
     *
     * @param xp 0以上
     */
    public void xp(double xp) {
        this.xp = Math.max(0.0, xp);
    }

    /** 性格。 */
    public Personality personality() {
        return personality;
    }

    /**
     * 性格を設定する。
     *
     * @param personality 性格（null 不可）
     */
    public void personality(Personality personality) {
        this.personality = personality;
    }

    /**
     * 個体値・基礎値を取得する。
     *
     * @param stat 対象能力
     * @return 基礎値
     */
    public double baseIv(StatType stat) {
        return baseIv.getOrDefault(stat, 0.0);
    }

    /**
     * 個体値・基礎値を設定する。
     *
     * @param stat 対象能力
     * @param value 値
     */
    public void baseIv(StatType stat, double value) {
        baseIv.put(stat, value);
    }

    /**
     * 個体値・上昇値を取得する。
     *
     * @param stat 対象能力
     * @return 1レベルあたりの上昇値
     */
    public double gainIv(StatType stat) {
        return gainIv.getOrDefault(stat, 0.0);
    }

    /**
     * 個体値・上昇値を設定する。
     *
     * @param stat 対象能力
     * @param value 値
     */
    public void gainIv(StatType stat, double value) {
        gainIv.put(stat, value);
    }

    /**
     * 現在能力（性格補正を含まない素の値）を取得する。
     *
     * @param stat 対象能力
     * @return 現在能力
     */
    public double current(StatType stat) {
        return current.getOrDefault(stat, 0.0);
    }

    /**
     * 現在能力を設定する。
     *
     * @param stat 対象能力
     * @param value 値
     */
    public void current(StatType stat, double value) {
        current.put(stat, value);
    }

    /** 現在のスタミナ残量。 */
    public double stamina() {
        return stamina;
    }

    /**
     * スタミナ残量を設定する（0〜最大スタミナにクランプ）。
     *
     * @param stamina 値
     */
    public void stamina(double stamina) {
        this.stamina = Math.max(0.0, Math.min(current(StatType.STAMINA_MAX), stamina));
    }

    /** 累積走行距離（ブロック）。 */
    public double totalDistance() {
        return totalDistance;
    }

    /**
     * 累積走行距離を設定する。
     *
     * @param totalDistance 値
     */
    public void totalDistance(double totalDistance) {
        this.totalDistance = Math.max(0.0, totalDistance);
    }

    /**
     * 累積走行距離を加算する。
     *
     * @param delta 加算量
     */
    public void addDistance(double delta) {
        totalDistance(totalDistance + delta);
    }
}
