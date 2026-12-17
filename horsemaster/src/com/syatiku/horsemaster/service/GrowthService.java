package com.syatiku.horsemaster.service;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 経験値の加算・レベルアップ処理と、属性への反映（設計書 §4 / §5.1）。
 */
public final class GrowthService {

    /** 経験値のソース。性格補正の掛かり先が異なる。 */
    public enum XpSource {
        /** 走行距離。 */
        MOVE,
        /** 餌（金のリンゴ）。 */
        FEED
    }

    private final HorseConfig config;
    private final HorseDataStore store;

    /** 騎乗セッション中かの判定。速度の single-writer を守るため RideEngine 配線後に差し替える。 */
    private Predicate<AbstractHorse> rideActiveCheck = horse -> false;

    /**
     * @param config config
     * @param store PDC ストア
     */
    public GrowthService(HorseConfig config, HorseDataStore store) {
        this.config = config;
        this.store = store;
    }

    /**
     * 騎乗中かどうかの判定を差し込む（設計書 §5.2 の single-writer 維持）。
     *
     * <p>騎乗中に MOVEMENT_SPEED を書いてよいのは RideEngine だけなので、
     * レベルアップ・/horse set・金リンゴ等からの静止速度の書き込みをここで抑止する。</p>
     *
     * @param check 騎乗セッションがあれば true を返す述語
     */
    public void setRideActiveCheck(Predicate<AbstractHorse> check) {
        this.rideActiveCheck = check == null ? horse -> false : check;
    }

    /**
     * 経験値を加算し、必要ならレベルアップまで処理して保存する。
     *
     * @param horse 対象の馬
     * @param data 対象データ（呼び出し側が保持しているメモリ表現）
     * @param amount 補正前の経験値
     * @param source 経験値ソース
     * @return 上がったレベル数
     */
    public int addXp(AbstractHorse horse, HorseData data, double amount, XpSource source) {
        return addXp(horse, data, amount, source, true);
    }

    /**
     * 経験値を加算し、必要ならレベルアップまで処理する。
     *
     * <p>騎乗中は RideEngine が持つ HorseData がその馬の正であり、PDC への書き戻しは
     * 降車・切断・disable 時にまとめて行う。そのため毎tick系の呼び出しでは
     * {@code persist=false} を指定して PDC 書き込みを抑止する。</p>
     *
     * @param horse 対象の馬
     * @param data 対象データ
     * @param amount 補正前の経験値
     * @param source 経験値ソース
     * @param persist PDC へ保存するなら true
     * @return 上がったレベル数
     */
    public int addXp(AbstractHorse horse, HorseData data, double amount, XpSource source, boolean persist) {
        if (amount <= 0.0) {
            return 0;
        }
        if (data.level() >= config.maxLevel()) {
            // 上限到達済み。xp は溜めない（オーバーフロー防止）
            data.xp(0.0);
            return 0;
        }
        Personality p = data.personality();
        double mult = p.xpAllMod() * (source == XpSource.MOVE ? p.xpMoveMod() : p.xpFeedMod());
        data.xp(data.xp() + amount * mult);

        int gained = 0;
        while (data.level() < config.maxLevel()) {
            double required = config.requiredXp(data.level());
            if (required <= 0.0 || data.xp() < required) {
                break;
            }
            data.xp(data.xp() - required);
            data.level(data.level() + 1);
            applyLevelGain(data);
            gained++;
        }
        if (data.level() >= config.maxLevel()) {
            data.xp(0.0);
        }

        if (gained > 0) {
            // 属性が変わるのはレベルアップ時だけ。毎回呼ぶと騎乗中に属性同期パケットが飛び続ける
            applyAttributes(horse, data);
        }
        if (persist) {
            store.save(horse, data);
        }
        if (gained > 0) {
            notifyLevelUp(horse, data);
        }
        return gained;
    }

    /** レベルアップ1回分の上昇を各Statへ加算し、caps でクランプする。 */
    private void applyLevelGain(HorseData data) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (StatType stat : StatType.values()) {
            double gain = data.gainIv(stat) * rng.nextDouble(0.9, 1.1);
            double next = Math.min(data.current(stat) + gain, config.cap(stat));
            data.current(stat, next);
        }
        // 最大スタミナが伸びた分は残量には自動加算しない（上限クランプのみ再適用）
        data.stamina(data.stamina());
    }

    /**
     * 静的属性（体力・ジャンプ・ノックバック耐性・速度）を setBaseValue で直接設定する。
     *
     * <p>AttributeModifier は使わない（多重適用事故の根絶）。性格補正は保存値に含めず
     * ここで掛ける。MOVEMENT_SPEED は段階4で RideEngine が毎tick上書きする。</p>
     *
     * @param horse 対象の馬
     * @param data 対象データ
     */
    public void applyAttributes(AbstractHorse horse, HorseData data) {
        Personality p = data.personality();

        double maxHealth = clampPositive(data.current(StatType.HEALTH) * p.healthMod());
        AttributeInstance health = horse.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            health.setBaseValue(maxHealth);
            if (horse.getHealth() > maxHealth) {
                horse.setHealth(maxHealth);
            }
        }

        AttributeInstance jump = horse.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null) {
            jump.setBaseValue(clampPositive(data.current(StatType.JUMP) * p.jumpMod()));
        }

        // 性格が変わった場合に元へ戻せるよう、常に設定する（力持ち以外は 0.0）
        AttributeInstance knockback = horse.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (knockback != null) {
            knockback.setBaseValue(Math.max(0.0, p.knockbackResist()));
        }

        applyStaticSpeed(horse, data);
    }

    /**
     * 非騎乗時の静止速度を設定する。段階4では RideEngine が騎乗中の毎tick計算で上書きし、
     * 降車時にこの値へ戻す。
     *
     * <p>騎乗セッション中は何もしない。RideEngine の毎tick計算（加速・ダッシュ・枯渇）を
     * 静止値で踏み潰すと1tickぶんワープしたような挙動になるため。復元は
     * {@code RideEngine#finishSession} がセッション除去<b>後</b>に呼ぶのでスキップされない。</p>
     *
     * @param horse 対象の馬
     * @param data 対象データ
     */
    public void applyStaticSpeed(AbstractHorse horse, HorseData data) {
        if (rideActiveCheck.test(horse)) {
            return;
        }
        AttributeInstance speed = horse.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            double value = data.current(StatType.SPEED) * data.personality().maxSpeedMod();
            speed.setBaseValue(Math.max(0.0, Math.min(value, config.cap(StatType.SPEED))));
        }
    }

    private static double clampPositive(double value) {
        return Math.max(0.1, value);
    }

    private void notifyLevelUp(AbstractHorse horse, HorseData data) {
        for (Entity passenger : horse.getPassengers()) {
            if (passenger instanceof Player player) {
                player.sendActionBar(Component.text("レベルアップ! Lv." + data.level(), NamedTextColor.GOLD));
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
            }
        }
    }
}
