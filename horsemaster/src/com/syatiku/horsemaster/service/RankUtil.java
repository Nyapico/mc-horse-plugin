package com.syatiku.horsemaster.service;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.StatType;

/**
 * 個体値をロール範囲内の位置に正規化して S〜E ランクに変換する（設計書 §3.4）。
 */
public final class RankUtil {

    private RankUtil() {
    }

    /**
     * 基礎値と上昇値の平均位置から Stat ごとの1ランクを求める。
     *
     * @param config config
     * @param data 対象データ
     * @param stat 対象能力
     * @return "S"〜"E"
     */
    public static String rank(HorseConfig config, HorseData data, StatType stat) {
        HorseConfig.IvRange range = config.ivRange(stat);
        double pBase = normalize(data.baseIv(stat), range.baseMin(), range.baseMax());
        double pGain = normalize(data.gainIv(stat), range.gainMin(), range.gainMax());
        return rankOf((pBase + pGain) / 2.0);
    }

    /**
     * 正規化位置をランク文字に変換する。
     *
     * @param p 0.0〜1.0
     * @return ランク
     */
    public static String rankOf(double p) {
        if (p >= 0.90) {
            return "S";
        }
        if (p >= 0.75) {
            return "A";
        }
        if (p >= 0.55) {
            return "B";
        }
        if (p >= 0.35) {
            return "C";
        }
        if (p >= 0.15) {
            return "D";
        }
        return "E";
    }

    private static double normalize(double value, double min, double max) {
        if (max <= min) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, (value - min) / (max - min)));
    }
}
