package com.syatiku.horsemaster.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 騎乗中の毎tick処理（設計書 §5.2〜§6.6）。
 *
 * <p>速度・ダッシュ・ゲージ・スタミナ・距離経験値・アクションバーを1箇所に集約する。
 * {@code MOVEMENT_SPEED} を触ってよいのは本クラス（騎乗中）と
 * {@link GrowthService#applyStaticSpeed(AbstractHorse, HorseData)}（復元）だけ。</p>
 *
 * <p>1本のグローバルタスク（period=1）が全 {@link RideSession} を回す。
 * 騎乗中の馬が0頭なら即 return するので非騎乗馬のtick負荷はゼロ。</p>
 */
public final class RideEngine {

    /** これを超える1tick移動はテレポート扱いで破棄する。 */
    private static final double TELEPORT_THRESHOLD = 2.0;
    /** 停止がこのtick数続いたら加速をリセットする。 */
    private static final int STOP_GRACE_TICKS = 5;
    /** ゲージ1目盛ぶんの内部値。 */
    private static final double GAUGE_UNIT = 20.0;
    /** 距離経験値をまとめて加算する間隔（tick）。 */
    private static final int XP_FLUSH_INTERVAL = 10;
    /** アクションバー更新間隔（tick）。 */
    private static final int ACTION_BAR_INTERVAL = 2;
    /** 騎乗直後に Lv・性格を付加表示する時間（tick）。 */
    private static final int INTRO_TICKS = 60;
    /** レベルアップ表示を保持する時間（tick）。 */
    public static final int LEVEL_UP_HOLD_TICKS = 40;
    /** ダッシュ失敗音のクールダウン（tick）。 */
    private static final int FAIL_SOUND_COOLDOWN = 10;
    /** 騎乗直後、vehicle の反映を待つ猶予tick。 */
    private static final int MOUNT_GRACE_TICKS = 5;
    /** ダッシュ中のパーティクル間隔（tick）。 */
    private static final int PARTICLE_INTERVAL = 2;
    /** スタミナバーの分割数。 */
    private static final int STAMINA_BAR_SEGMENTS = 10;
    /** 非騎乗中のスタミナ回復をまとめ適用する際の上限（秒）。 */
    private static final double OFFLINE_REGEN_MAX_SECONDS = 86_400.0;
    /** ダッシュゲージの保持記録を破棄するまでの時間（ミリ秒）。 */
    private static final long GAUGE_MEMORY_TTL_MILLIS = 30L * 60L * 1000L;

    /**
     * 1騎乗ぶんの非永続状態（設計書 §6.1）。
     *
     * <p>この間は {@link #data()} がその馬のデータの正となる。PDC への書き戻しは
     * 降車・切断・死亡・disable の時だけ行う。</p>
     */
    public static final class RideSession {

        private final AbstractHorse horse;
        private final Player rider;
        private final HorseData data;

        private double gauge;
        private double gaugeCapacity;

        private int dashTicksLeft;
        private double dashFactor = 1.0;
        private int fadeTicksLeft;
        private int fadeTotalTicks;
        private double fadeFrom = 1.0;

        private int movingTicks;
        private int stopTicks;
        private double lastX;
        private double lastZ;
        private UUID worldId;
        private boolean hasLastPos;

        private boolean prevSprint;
        private boolean exhausted;
        private int failSoundCooldown;

        private double pendingDistance;
        private int ageTicks;
        private int actionBarHoldTicks;

        private RideSession(AbstractHorse horse, Player rider, HorseData data) {
            this.horse = horse;
            this.rider = rider;
            this.data = data;
        }

        /** 対象の馬。 */
        public AbstractHorse horse() {
            return horse;
        }

        /** 騎乗者。 */
        public Player rider() {
            return rider;
        }

        /** 騎乗中の正データ（メモリが正）。 */
        public HorseData data() {
            return data;
        }

        /**
         * 常時アクションバーの更新を一時停止する（レベルアップ表示を潰さないため）。
         *
         * @param ticks 停止するtick数
         */
        public void holdActionBar(int ticks) {
            actionBarHoldTicks = Math.max(actionBarHoldTicks, ticks);
        }
    }

    private final Plugin plugin;
    private final HorseConfig config;
    private final HorseDataStore store;
    private final GrowthService growth;

    /**
     * 降車時のダッシュゲージ残量。降車→即再騎乗でゲージが全快する抜け道を塞ぐ（非永続）。
     *
     * @param gauge 降車時点のゲージ内部値
     * @param millis 降車時刻（epoch ミリ秒）
     */
    private record GaugeMemo(double gauge, long millis) {
    }

    /** 馬 UUID → セッション。 */
    private final Map<UUID, RideSession> sessions = new HashMap<>();
    /** 馬 UUID → 降車時のゲージ記録。サーバー再起動で消える（=全快扱い）。 */
    private final Map<UUID, GaugeMemo> gaugeMemory = new HashMap<>();
    /** 騎乗者 UUID → 馬 UUID（切断時の逆引き用）。 */
    private final Map<UUID, UUID> riderToHorse = new HashMap<>();

    private BukkitTask task;

    /**
     * @param plugin タスク登録に使うプラグイン
     * @param config config
     * @param store PDC ストア
     * @param growth 成長・属性反映
     */
    public RideEngine(Plugin plugin, HorseConfig config, HorseDataStore store, GrowthService growth) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
        this.growth = growth;
    }

    // --- ライフサイクル ---

    /** 毎tickタスクを開始する。 */
    public void start() {
        if (task != null) {
            return;
        }
        task = new BukkitRunnable() {
            @Override
            public void run() {
                tickAll();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** タスクを止め、全セッションを解除する（disable 時）。 */
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        endAll();
    }

    /** 全セッションを解除し、速度復元と PDC flush を行う。 */
    public void endAll() {
        for (RideSession session : new ArrayList<>(sessions.values())) {
            endRide(session.horse, true);
        }
        sessions.clear();
        riderToHorse.clear();
    }

    // --- 登録・解除 ---

    /**
     * 騎乗を開始する（MountListener から呼ぶ）。管理対象外・二重登録は無視する。
     *
     * @param horse 対象の馬
     * @param rider 騎乗者
     */
    public void beginRide(AbstractHorse horse, Player rider) {
        if (sessions.containsKey(horse.getUniqueId())) {
            return;
        }
        Optional<HorseData> loaded = store.load(horse);
        if (loaded.isEmpty()) {
            return;
        }
        HorseData data = loaded.get();
        applyOfflineStaminaRegen(horse, data);
        // 体力・ジャンプ等が何らかの理由でずれていても騎乗開始時に整合させる（setBaseValue なので冪等）
        growth.applyAttributes(horse, data);

        RideSession session = new RideSession(horse, rider, data);
        Personality p = data.personality();
        session.gaugeCapacity = Math.max(GAUGE_UNIT,
                (config.dashGaugeMax() - p.gaugeMaxPenalty()) * GAUGE_UNIT);
        session.gauge = restoreGauge(horse, p, session.gaugeCapacity);
        session.exhausted = data.stamina() <= 0.0;

        Location loc = horse.getLocation();
        session.lastX = loc.getX();
        session.lastZ = loc.getZ();
        session.worldId = loc.getWorld().getUID();
        session.hasLastPos = true;

        sessions.put(horse.getUniqueId(), session);
        riderToHorse.put(rider.getUniqueId(), horse.getUniqueId());
        // 消費済みの降車時刻を残すと、次に flush 無しで終わった時に二重回復してしまう
        store.setLastDismount(horse, 0L);
    }

    /**
     * 騎乗を終了する。速度を静止値へ戻し、必要なら PDC へ flush する。
     *
     * @param horse 対象の馬
     * @param flush PDC へ書き戻すなら true（死亡時は false）
     */
    public void endRide(AbstractHorse horse, boolean flush) {
        RideSession session = sessions.remove(horse.getUniqueId());
        if (session == null) {
            return;
        }
        riderToHorse.remove(session.rider.getUniqueId(), horse.getUniqueId());
        finishSession(session, flush);
    }

    /**
     * 騎乗者から逆引きしてセッションを解除する（切断時）。
     *
     * @param riderId 騎乗者の UUID
     * @param flush PDC へ書き戻すなら true
     */
    public void endRideByRider(UUID riderId, boolean flush) {
        UUID horseId = riderToHorse.remove(riderId);
        if (horseId == null) {
            return;
        }
        RideSession session = sessions.remove(horseId);
        if (session == null) {
            return;
        }
        finishSession(session, flush);
    }

    private void finishSession(RideSession session, boolean flush) {
        AbstractHorse horse = session.horse;
        HorseData data = session.data;
        // 死亡した馬は復元も保存も不要（データはエンティティごと消える）
        if (horse.isDead()) {
            gaugeMemory.remove(horse.getUniqueId());
            return;
        }
        rememberGauge(session);
        flushPendingDistance(session);
        growth.applyStaticSpeed(horse, data);
        if (flush) {
            store.save(horse, data);
            store.setLastDismount(horse, System.currentTimeMillis());
        }
    }

    /**
     * PDC を外部から直接書き換えた後（/horse reroll など）に、騎乗中セッションを
     * 作り直して整合を取る。騎乗していなければ何もしない。
     *
     * @param horse 対象の馬
     */
    public void refresh(AbstractHorse horse) {
        RideSession session = sessions.get(horse.getUniqueId());
        if (session == null) {
            return;
        }
        Player rider = session.rider;
        // 古いデータでの経験値加算・PDC 書き戻しを避けてから作り直す
        session.pendingDistance = 0.0;
        endRide(horse, false);
        beginRide(horse, rider);
    }

    /**
     * 指定の馬に騎乗セッションがあれば返す。騎乗中はこの中の
     * {@link RideSession#data()} が正なので、外部からスタミナ等を書き換える場合は必ずこちらを使う。
     *
     * @param horse 対象の馬
     * @return セッション。無ければ null
     */
    public RideSession sessionFor(AbstractHorse horse) {
        return sessions.get(horse.getUniqueId());
    }

    /**
     * 非騎乗中に経過した時間ぶんのスタミナを、停止時レートでまとめて回復する（設計書 §6.5）。
     * これにより非騎乗馬の常時tickが不要になる。
     */
    private void applyOfflineStaminaRegen(AbstractHorse horse, HorseData data) {
        long last = store.lastDismount(horse);
        if (last <= 0L) {
            return;
        }
        double seconds = (System.currentTimeMillis() - last) / 1000.0;
        if (seconds <= 0.0) {
            return;
        }
        seconds = Math.min(seconds, OFFLINE_REGEN_MAX_SECONDS);
        data.stamina(data.stamina() + seconds * config.staminaIdleRegenPerSecond());
    }

    /** 降車時のゲージ残量を覚えておく（降車→即再騎乗での全快を防ぐ）。 */
    private void rememberGauge(RideSession session) {
        long now = System.currentTimeMillis();
        purgeGaugeMemory(now);
        gaugeMemory.put(session.horse.getUniqueId(), new GaugeMemo(session.gauge, now));
    }

    /**
     * 降車時のゲージ残量を復元し、降車からの経過時間ぶんを停止時の回復レートで戻す。
     * 記録が無ければ満タン（サーバー再起動後や初回騎乗）。
     */
    private double restoreGauge(AbstractHorse horse, Personality p, double capacity) {
        long now = System.currentTimeMillis();
        purgeGaugeMemory(now);
        GaugeMemo memo = gaugeMemory.remove(horse.getUniqueId());
        if (memo == null) {
            return capacity;
        }
        double seconds = Math.max(0.0, (now - memo.millis()) / 1000.0);
        // 停止時の回復レート（毎tick量 × 20）
        double perSecond = GAUGE_UNIT / Math.max(0.01, config.dashRegenSecondsPerUnit())
                * config.dashIdleRegenMultiplier() * p.gaugeRegenMod();
        return Math.max(0.0, Math.min(capacity, memo.gauge() + seconds * perSecond));
    }

    /** 古くなったゲージ記録を捨てる（マップの肥大防止）。 */
    private void purgeGaugeMemory(long now) {
        gaugeMemory.entrySet().removeIf(e -> now - e.getValue().millis() > GAUGE_MEMORY_TTL_MILLIS);
    }

    // --- 毎tick ---

    private void tickAll() {
        if (sessions.isEmpty()) {
            return;
        }
        for (RideSession session : new ArrayList<>(sessions.values())) {
            if (!isSessionAlive(session)) {
                endRide(session.horse, true);
                continue;
            }
            tickSession(session);
        }
    }

    private boolean isSessionAlive(RideSession session) {
        if (!session.horse.isValid() || session.horse.isDead()) {
            return false;
        }
        if (!session.rider.isOnline() || !session.rider.isValid()) {
            return false;
        }
        // 騎乗直後は EntityMountEvent(MONITOR) の時点でまだ vehicle が入っていないことがある
        if (session.ageTicks < MOUNT_GRACE_TICKS) {
            return true;
        }
        return session.rider.getVehicle() == session.horse;
    }

    private void tickSession(RideSession session) {
        session.ageTicks++;
        HorseData data = session.data;
        Personality p = data.personality();

        // 2. 座標サンプリング
        double moved = sampleMovement(session);
        boolean moving = moved >= config.accelMoveThreshold();
        boolean running = moved >= config.staminaRunThreshold();

        if (moving) {
            session.movingTicks++;
            session.stopTicks = 0;
        } else {
            session.stopTicks++;
            if (session.stopTicks >= STOP_GRACE_TICKS) {
                session.movingTicks = 0;
            }
        }

        // 3. 距離経験値（10tickごとにまとめて加算。毎tickのレベル判定と PDC 書き込みを避ける）
        if (moving && session.horse.getVehicle() == null) {
            // 馬自身がボート・トロッコ等に載っている間は距離を数えない
            session.pendingDistance += moved;
        }
        if (session.ageTicks % XP_FLUSH_INTERVAL == 0) {
            flushPendingDistance(session);
        }

        // 4. スプリント入力のエッジ検出（騎乗直前から押しっぱなしでの暴発を防ぐため初回は拾わない）
        boolean sprint = session.rider.getCurrentInput().isSprint();
        if (sprint && !session.prevSprint && session.ageTicks > 1) {
            tryDash(session);
        }
        session.prevSprint = sprint;
        if (session.failSoundCooldown > 0) {
            session.failSoundCooldown--;
        }

        // 5. ダッシュ残時間／減衰・ゲージ回復・スタミナ
        updateDash(session);
        updateGauge(session, p, running);
        updateStamina(session, p, moving, running);

        // 6. 速度の一元計算
        applySpeed(session, p);

        // 7. アクションバー（レベルアップ表示中は上書きしない）
        if (session.actionBarHoldTicks > 0) {
            session.actionBarHoldTicks--;
        } else if (session.ageTicks % ACTION_BAR_INTERVAL == 0) {
            sendActionBar(session);
        }
    }

    /** 水平移動量を返す。テレポート・ワールド変更は破棄して 0 を返す。 */
    private double sampleMovement(RideSession session) {
        Location loc = session.horse.getLocation();
        UUID world = loc.getWorld().getUID();
        double moved = 0.0;
        if (session.hasLastPos && world.equals(session.worldId)) {
            double dx = loc.getX() - session.lastX;
            double dz = loc.getZ() - session.lastZ;
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d <= TELEPORT_THRESHOLD) {
                moved = d;
            }
        }
        session.lastX = loc.getX();
        session.lastZ = loc.getZ();
        session.worldId = world;
        session.hasLastPos = true;
        return moved;
    }

    private void flushPendingDistance(RideSession session) {
        if (session.pendingDistance <= 0.0) {
            return;
        }
        double distance = session.pendingDistance;
        session.pendingDistance = 0.0;
        session.data.addDistance(distance);
        // persist=false: PDC への書き戻しは降車・切断・disable 時にまとめて行う
        int gained = growth.addXp(session.horse, session.data, distance * config.xpPerBlock(),
                GrowthService.XpSource.MOVE, false);
        if (gained > 0) {
            session.holdActionBar(LEVEL_UP_HOLD_TICKS);
        }
    }

    // --- ダッシュ ---

    private void tryDash(RideSession session) {
        HorseData data = session.data;
        Personality p = data.personality();
        double staminaCost = config.dashStaminaCost() * p.staminaCostMod();

        boolean ok = session.dashTicksLeft <= 0
                && !session.exhausted
                && session.gauge >= GAUGE_UNIT
                && data.stamina() >= staminaCost;
        if (!ok) {
            if (session.failSoundCooldown <= 0) {
                session.horse.getWorld().playSound(session.horse.getLocation(),
                        Sound.ENTITY_HORSE_BREATHE, 1.0f, 1.0f);
                session.failSoundCooldown = FAIL_SOUND_COOLDOWN;
            }
            return;
        }

        session.gauge -= GAUGE_UNIT;
        data.stamina(data.stamina() - staminaCost);
        session.dashTicksLeft = Math.max(1,
                (int) Math.round(config.dashDurationTicks() * p.dashDurationMod()));
        session.dashFactor = 1.0 + config.dashSpeedBonus() * p.dashSpeedMod();
        session.fadeTicksLeft = 0;
        session.fadeTotalTicks = 0;
        session.horse.getWorld().playSound(session.horse.getLocation(),
                Sound.ENTITY_HORSE_GALLOP, 1.0f, 1.0f);
    }

    private void updateDash(RideSession session) {
        if (session.dashTicksLeft > 0) {
            session.dashTicksLeft--;
            if (session.ageTicks % PARTICLE_INTERVAL == 0) {
                Location loc = session.horse.getLocation();
                session.horse.getWorld().spawnParticle(Particle.CLOUD,
                        loc.getX(), loc.getY() + 0.2, loc.getZ(), 3, 0.3, 0.05, 0.3, 0.01);
            }
            if (session.dashTicksLeft == 0) {
                // 減衰開始（我慢強いは fadeTicks×2 で減速しにくい）
                session.fadeTotalTicks = Math.max(1, (int) Math.round(
                        config.dashFadeTicks() * session.data.personality().dashFadeMod()));
                session.fadeTicksLeft = session.fadeTotalTicks;
                session.fadeFrom = session.dashFactor;
            }
            return;
        }
        if (session.fadeTicksLeft > 0) {
            session.fadeTicksLeft--;
            if (session.fadeTicksLeft <= 0) {
                session.dashFactor = 1.0;
                session.fadeTotalTicks = 0;
            } else {
                double t = (double) session.fadeTicksLeft / session.fadeTotalTicks;
                session.dashFactor = 1.0 + (session.fadeFrom - 1.0) * t;
            }
        }
    }

    // --- ゲージ ---

    private void updateGauge(RideSession session, Personality p, boolean running) {
        if (session.dashTicksLeft > 0) {
            // ダッシュ中は回復しない
            return;
        }
        // 「1目盛(=20) を regen-seconds-per-unit 秒で回復する」を毎tick量に直したもの
        // 0 設定での除算（Infinity/NaN）を防ぐ。restoreGauge と同じガード
        double perTick = GAUGE_UNIT / (Math.max(0.01, config.dashRegenSecondsPerUnit()) * 20.0);
        if (!running) {
            // 停止・歩行中は高速回復
            perTick *= config.dashIdleRegenMultiplier();
        }
        perTick *= p.gaugeRegenMod();
        session.gauge = Math.min(session.gaugeCapacity, session.gauge + perTick);
    }

    // --- スタミナ ---

    private void updateStamina(RideSession session, Personality p, boolean moving, boolean running) {
        HorseData data = session.data;
        if (running) {
            double drain = config.staminaRunDrainPerSecond() / 20.0 * p.staminaCostMod();
            data.stamina(data.stamina() - drain);
        } else if (moving) {
            data.stamina(data.stamina() + config.staminaWalkRegenPerSecond() / 20.0);
        } else {
            data.stamina(data.stamina() + config.staminaIdleRegenPerSecond() / 20.0);
        }

        // 枯渇のヒステリシス（0で枯渇、閾値まで戻ったら解除）
        if (!session.exhausted && data.stamina() <= 0.0) {
            session.exhausted = true;
        } else if (session.exhausted
                && data.stamina() >= config.staminaExhaustRecoverThreshold()) {
            session.exhausted = false;
        }
    }

    // --- 速度 ---

    private void applySpeed(RideSession session, Personality p) {
        AttributeInstance attribute = session.horse.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attribute == null) {
            return;
        }
        double rampTicks = Math.max(1.0, config.accelRampTicks() / Math.max(0.01, p.accelMod()));
        double accelFactor = config.accelStartFactor()
                + (1.0 - config.accelStartFactor()) * Math.min(1.0, session.movingTicks / rampTicks);
        double exhaustFactor = session.exhausted ? config.staminaExhaustSpeedMultiplier() : 1.0;

        double finalSpeed = session.data.current(StatType.SPEED)
                * p.maxSpeedMod()
                * accelFactor
                * session.dashFactor
                * exhaustFactor;
        // caps.speed は成長上限なのでここでは使わない（ダッシュぶんが頭打ちになってしまう）
        finalSpeed = Math.max(0.0, Math.min(finalSpeed, config.maxSpeedAbsolute()));

        if (Math.abs(attribute.getBaseValue() - finalSpeed) > 1.0e-6) {
            attribute.setBaseValue(finalSpeed);
        }
    }

    // --- UI ---

    private void sendActionBar(RideSession session) {
        HorseData data = session.data;
        int units = (int) Math.round(session.gaugeCapacity / GAUGE_UNIT);
        int filled = (int) Math.floor(session.gauge / GAUGE_UNIT);
        filled = Math.max(0, Math.min(units, filled));

        Component gauge = Component.empty();
        for (int i = 0; i < units; i++) {
            gauge = gauge.append(Component.text("⚡",
                    i < filled ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY));
        }

        double max = Math.max(0.0001, data.current(StatType.STAMINA_MAX));
        double ratio = Math.max(0.0, Math.min(1.0, data.stamina() / max));
        int barFilled = (int) Math.round(ratio * STAMINA_BAR_SEGMENTS);
        NamedTextColor staminaColor;
        if (session.exhausted) {
            staminaColor = NamedTextColor.RED;
        } else if (ratio < 0.4) {
            staminaColor = NamedTextColor.GOLD;
        } else {
            staminaColor = NamedTextColor.GREEN;
        }
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < STAMINA_BAR_SEGMENTS; i++) {
            bar.append(i < barFilled ? '█' : '░');
        }

        Component line = Component.empty();
        if (session.ageTicks <= INTRO_TICKS) {
            line = line.append(Component.text("Lv." + data.level() + " ", NamedTextColor.AQUA))
                    .append(Component.text(xpBar(data), NamedTextColor.DARK_AQUA))
                    .append(Component.text(" " + data.personality().displayName() + "  ",
                            NamedTextColor.LIGHT_PURPLE));
        }
        line = line.append(gauge)
                .append(Component.text("  "))
                .append(Component.text(bar.toString(), staminaColor))
                .append(Component.text(" " + (int) Math.round(ratio * 100) + "%", staminaColor));

        session.rider.sendActionBar(line);
    }

    /** 次レベルまでの進捗を5目盛で表す。 */
    private String xpBar(HorseData data) {
        int segments = 5;
        double progress;
        if (data.level() >= config.maxLevel()) {
            progress = 1.0;
        } else {
            double required = config.requiredXp(data.level());
            progress = required <= 0.0 ? 1.0 : Math.max(0.0, Math.min(1.0, data.xp() / required));
        }
        int filled = (int) Math.round(progress * segments);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < segments; i++) {
            sb.append(i < filled ? '三' : '‥');
        }
        return sb.append(']').toString();
    }
}
