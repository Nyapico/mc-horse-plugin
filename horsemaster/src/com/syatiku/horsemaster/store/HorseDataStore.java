package com.syatiku.horsemaster.store;

import java.util.EnumMap;
import java.util.Optional;
import java.util.logging.Logger;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import com.syatiku.horsemaster.model.HorseData;
import com.syatiku.horsemaster.model.Personality;
import com.syatiku.horsemaster.model.StatType;

/**
 * PDC 読み書きの唯一の窓口（設計書 §2.2）。
 */
public final class HorseDataStore {

    /** 現在のスキーマ版。 */
    public static final int SCHEMA_VERSION = 1;

    private final Logger logger;

    private final NamespacedKey keyManaged;
    private final NamespacedKey keyVersion;
    private final NamespacedKey keyLevel;
    private final NamespacedKey keyXp;
    private final NamespacedKey keyPersonality;
    private final NamespacedKey keyStamina;
    private final NamespacedKey keyDistance;
    private final NamespacedKey keyLastDismount;
    private final NamespacedKey keySterile;
    private final EnumMap<StatType, NamespacedKey> keyBaseIv = new EnumMap<>(StatType.class);
    private final EnumMap<StatType, NamespacedKey> keyGainIv = new EnumMap<>(StatType.class);
    private final EnumMap<StatType, NamespacedKey> keyCurrent = new EnumMap<>(StatType.class);

    /**
     * @param plugin NamespacedKey の名前空間に使うプラグイン
     */
    public HorseDataStore(Plugin plugin) {
        this.logger = plugin.getLogger();
        this.keyManaged = new NamespacedKey(plugin, "managed");
        this.keyVersion = new NamespacedKey(plugin, "version");
        this.keyLevel = new NamespacedKey(plugin, "level");
        this.keyXp = new NamespacedKey(plugin, "xp");
        this.keyPersonality = new NamespacedKey(plugin, "personality");
        this.keyStamina = new NamespacedKey(plugin, "stamina");
        this.keyDistance = new NamespacedKey(plugin, "distance");
        this.keyLastDismount = new NamespacedKey(plugin, "last_dismount");
        this.keySterile = new NamespacedKey(plugin, "sterile");
        for (StatType stat : StatType.values()) {
            keyBaseIv.put(stat, new NamespacedKey(plugin, "iv_base_" + stat.pdcSuffix()));
            keyGainIv.put(stat, new NamespacedKey(plugin, "iv_gain_" + stat.pdcSuffix()));
            keyCurrent.put(stat, new NamespacedKey(plugin, "cur_" + stat.pdcSuffix()));
        }
    }

    /**
     * 管理対象かどうかを判定する。managed キーの存在が唯一の判定方法。
     *
     * @param horse 対象の馬
     * @return 管理下なら true
     */
    public boolean isManaged(AbstractHorse horse) {
        return horse.getPersistentDataContainer().has(keyManaged, PersistentDataType.BYTE);
    }

    /**
     * PDC から読み込む。
     *
     * @param horse 対象の馬
     * @return 管理下でなければ empty
     */
    public Optional<HorseData> load(AbstractHorse horse) {
        PersistentDataContainer pdc = horse.getPersistentDataContainer();
        if (!pdc.has(keyManaged, PersistentDataType.BYTE)) {
            return Optional.empty();
        }
        HorseData data = new HorseData();
        data.level(pdc.getOrDefault(keyLevel, PersistentDataType.INTEGER, 1));
        data.xp(pdc.getOrDefault(keyXp, PersistentDataType.DOUBLE, 0.0));

        String personalityName = pdc.get(keyPersonality, PersistentDataType.STRING);
        Personality personality = Personality.byName(personalityName);
        if (personality == null) {
            personality = Personality.random();
            logger.warning("不明な性格 '" + personalityName + "' を検出したため "
                    + personality.name() + " に振り直しました (entity=" + horse.getUniqueId() + ")");
            pdc.set(keyPersonality, PersistentDataType.STRING, personality.name());
        }
        data.personality(personality);

        for (StatType stat : StatType.values()) {
            data.baseIv(stat, pdc.getOrDefault(keyBaseIv.get(stat), PersistentDataType.DOUBLE, 0.0));
            data.gainIv(stat, pdc.getOrDefault(keyGainIv.get(stat), PersistentDataType.DOUBLE, 0.0));
            data.current(stat, pdc.getOrDefault(keyCurrent.get(stat), PersistentDataType.DOUBLE, 0.0));
        }
        // stamina は current(STAMINA_MAX) が入った後でないとクランプが効かない
        data.stamina(pdc.getOrDefault(keyStamina, PersistentDataType.DOUBLE, data.current(StatType.STAMINA_MAX)));
        data.totalDistance(pdc.getOrDefault(keyDistance, PersistentDataType.DOUBLE, 0.0));
        return Optional.of(data);
    }

    /**
     * PDC へ書き込む。
     *
     * @param horse 対象の馬
     * @param data 書き込むデータ
     */
    public void save(AbstractHorse horse, HorseData data) {
        PersistentDataContainer pdc = horse.getPersistentDataContainer();
        pdc.set(keyManaged, PersistentDataType.BYTE, (byte) 1);
        pdc.set(keyVersion, PersistentDataType.INTEGER, SCHEMA_VERSION);
        pdc.set(keyLevel, PersistentDataType.INTEGER, data.level());
        pdc.set(keyXp, PersistentDataType.DOUBLE, data.xp());
        pdc.set(keyPersonality, PersistentDataType.STRING, data.personality().name());
        for (StatType stat : StatType.values()) {
            pdc.set(keyBaseIv.get(stat), PersistentDataType.DOUBLE, data.baseIv(stat));
            pdc.set(keyGainIv.get(stat), PersistentDataType.DOUBLE, data.gainIv(stat));
            pdc.set(keyCurrent.get(stat), PersistentDataType.DOUBLE, data.current(stat));
        }
        pdc.set(keyStamina, PersistentDataType.DOUBLE, data.stamina());
        pdc.set(keyDistance, PersistentDataType.DOUBLE, data.totalDistance());
    }

    /**
     * 前回降車した時刻を取得する（非騎乗中のスタミナ回復量の計算に使う）。
     *
     * @param horse 対象の馬
     * @return epoch ミリ秒。未記録なら 0
     */
    public long lastDismount(AbstractHorse horse) {
        return horse.getPersistentDataContainer()
                .getOrDefault(keyLastDismount, PersistentDataType.LONG, 0L);
    }

    /**
     * 降車時刻を記録する。
     *
     * @param horse 対象の馬
     * @param epochMillis epoch ミリ秒
     */
    public void setLastDismount(AbstractHorse horse, long epochMillis) {
        horse.getPersistentDataContainer().set(keyLastDismount, PersistentDataType.LONG, epochMillis);
    }

    /**
     * 繁殖できない個体かどうか（飼い主がハサミを使った馬）。
     *
     * <p>HorseData には持たせず PDC 直読みにしている。save() は HorseData の全項目を
     * 書き戻すので、騎乗中セッションなど HorseData を経由しない経路で去勢すると
     * 後の save() でフラグが消えてしまうため。</p>
     *
     * @param horse 対象の馬
     * @return 繁殖不可なら true
     */
    public boolean isSterile(AbstractHorse horse) {
        return horse.getPersistentDataContainer().has(keySterile, PersistentDataType.BYTE);
    }

    /**
     * 繁殖不可の印を付ける。プレイヤー側から取り消す手段は無い（/horse fertile は OP 限定）。
     *
     * @param horse 対象の馬
     */
    public void setSterile(AbstractHorse horse) {
        horse.getPersistentDataContainer().set(keySterile, PersistentDataType.BYTE, (byte) 1);
    }

    /**
     * 繁殖不可の印を消す（誤操作の救済用）。
     *
     * @param horse 対象の馬
     * @return 実際に印が付いていて消したなら true
     */
    public boolean clearSterile(AbstractHorse horse) {
        PersistentDataContainer pdc = horse.getPersistentDataContainer();
        if (!pdc.has(keySterile, PersistentDataType.BYTE)) {
            return false;
        }
        pdc.remove(keySterile);
        return true;
    }
}
