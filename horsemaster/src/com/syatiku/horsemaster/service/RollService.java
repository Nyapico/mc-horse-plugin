package com.syatiku.horsemaster.service;

import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.entity.AbstractHorse;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.store.HorseDataStore;

/**
 * 個体値・性格のロール（設計書 §3）。
 */
public final class RollService {

    /** 遺伝時に許す、野良ロール上限からの超過率。 */
    private static final double INHERIT_MAX_OVERSHOOT = 1.1;

    private final HorseConfig config;
    private final HorseDataStore store;
    private final GrowthService growth;

    /**
     * @param config config
     * @param store PDC ストア
     * @param growth 属性反映に使う
     */
    public RollService(HorseConfig config, HorseDataStore store, GrowthService growth) {
        this.config = config;
        this.store = store;
        this.growth = growth;
    }

    /**
     * 未管理の馬を野良ロールして管理下に入れる。既に managed なら何もしない（冪等）。
     *
     * @param horse 対象の馬
     * @return 実際にロールしたら true
     */
    public boolean rollIfUnmanaged(AbstractHorse horse) {
        if (store.isManaged(horse)) {
            return false;
        }
        forceRollWild(horse);
        return true;
    }

    /**
     * 野良ロールを強制実行する（/horse reroll 用）。
     *
     * @param horse 対象の馬
     * @return 生成されたデータ
     */
    public HorseData forceRollWild(AbstractHorse horse) {
        HorseData data = new HorseData();
        data.personality(Personality.random());
        data.level(1);
        data.xp(0.0);
        data.totalDistance(0.0);

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (StatType stat : StatType.values()) {
            HorseConfig.IvRange range = config.ivRange(stat);
            double bias = data.personality().ivBias(stat);
            double base = skewed(rng, range.baseMin(), range.baseMax(), bias);
            double gain = skewed(rng, range.gainMin(), range.gainMax(), bias);
            data.baseIv(stat, base);
            data.gainIv(stat, gain);
            // バニラが持っていた元の属性値は捨てる（基礎値で上書き）。
            // iv.base-max が caps を超える設定でも Lv1 から安全上限を破らないようクランプする
            // （baseIv 側はロール結果のまま＝表示用の真値）
            data.current(stat, Math.min(base, config.cap(stat)));
        }
        data.stamina(data.current(StatType.STAMINA_MAX));

        growth.applyAttributes(horse, data);
        store.save(horse, data);
        return data;
    }

    /**
     * 繁殖で産まれた子をロールして管理下に入れる（設計書 §3.3）。
     *
     * <p>両親とも managed なら遺伝ロール、片方でも未管理なら野良ロールにフォールバックする。
     * 既に managed な子（何らかの理由で二重発火した場合）は何もしない（冪等）。</p>
     *
     * @param child 産まれた子馬
     * @param mother 母。未管理・null 可
     * @param father 父。未管理・null 可
     * @return 生成されたデータ。既に managed なら null
     */
    public HorseData rollBred(AbstractHorse child, AbstractHorse mother, AbstractHorse father) {
        if (store.isManaged(child)) {
            return null;
        }
        Optional<HorseData> mom = mother == null ? Optional.empty() : store.load(mother);
        Optional<HorseData> dad = father == null ? Optional.empty() : store.load(father);
        if (mom.isEmpty() || dad.isEmpty()) {
            return forceRollWild(child);
        }
        return rollInherited(child, mom.get(), dad.get());
    }

    /** 両親の個体値と性格を引き継いだ子を作る。 */
    private HorseData rollInherited(AbstractHorse child, HorseData mom, HorseData dad) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        HorseData data = new HorseData();
        data.personality(inheritPersonality(rng, mom, dad));
        data.level(1);
        data.xp(0.0);
        data.totalDistance(0.0);

        double spread = Math.max(0.0, config.ivSpread());
        for (StatType stat : StatType.values()) {
            HorseConfig.IvRange range = config.ivRange(stat);
            double base = inherit(rng, mom.baseIv(stat), dad.baseIv(stat), spread,
                    range.baseMin(), range.baseMax());
            double gain = inherit(rng, mom.gainIv(stat), dad.gainIv(stat), spread,
                    range.gainMin(), range.gainMax());
            data.baseIv(stat, base);
            data.gainIv(stat, gain);
            // 親超え（×1.1）を許すぶん、current は caps でクランプする（baseIv は真値のまま）
            data.current(stat, Math.min(base, config.cap(stat)));
        }
        data.stamina(data.current(StatType.STAMINA_MAX));

        growth.applyAttributes(child, data);
        store.save(child, data);
        return data;
    }

    /** 性格は父 45% / 母 45% / ランダム 10%（確率は config）。 */
    private Personality inheritPersonality(ThreadLocalRandom rng, HorseData mom, HorseData dad) {
        double father = Math.max(0.0, config.personalityFather());
        double mother = Math.max(0.0, config.personalityMother());
        double total = father + mother;
        if (total > 1.0) {
            // 合計が1を超える設定でもランダム枠が負にならないよう正規化する
            father /= total;
            mother /= total;
        }
        double u = rng.nextDouble();
        if (u < father) {
            return dad.personality();
        }
        if (u < father + mother) {
            return mom.personality();
        }
        return Personality.random();
    }

    /**
     * 両親の平均に振れ幅を掛け、[min, max×1.1] にクランプする。
     * 親超えは許すが暴走はさせない（設計書 §3.3）。
     */
    private static double inherit(ThreadLocalRandom rng, double momValue, double dadValue,
            double spread, double min, double max) {
        double average = (momValue + dadValue) / 2.0;
        double factor = spread <= 0.0 ? 1.0 : rng.nextDouble(1.0 - spread, 1.0 + spread);
        return Math.max(min, Math.min(average * factor, max * INHERIT_MAX_OVERSHOOT));
    }

    /**
     * 一様乱数に性格の偏りを掛けて範囲内の値を求める。
     * {@code u^(1-bias)} 形式で、bias&gt;0 なら高値寄りになる。
     *
     * @param rng 乱数源
     * @param min 下限
     * @param max 上限
     * @param bias -1.0〜+1.0
     * @return ロール結果
     */
    public static double skewed(ThreadLocalRandom rng, double min, double max, double bias) {
        if (max <= min) {
            return min;
        }
        double u = rng.nextDouble();
        double clamped = Math.max(-0.95, Math.min(0.95, bias));
        double p = Math.pow(u, 1.0 - clamped);
        return min + (max - min) * p;
    }
}
