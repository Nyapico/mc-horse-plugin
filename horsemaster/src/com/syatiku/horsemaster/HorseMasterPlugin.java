package com.syatiku.horsemaster;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import com.syatiku.horsemaster.command.HorseCommand;
import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.hook.TownyTownAccess;
import com.syatiku.horsemaster.listener.BreedListener;
import com.syatiku.horsemaster.listener.InteractListener;
import com.syatiku.horsemaster.listener.MountListener;
import com.syatiku.horsemaster.listener.TameListener;
import com.syatiku.horsemaster.listener.TownRideListener;
import com.syatiku.horsemaster.service.EggService;
import com.syatiku.horsemaster.service.GrowthService;
import com.syatiku.horsemaster.service.RideEngine;
import com.syatiku.horsemaster.service.RollService;
import com.syatiku.horsemaster.store.HorseDataStore;

/**
 * HorseMaster 本体。起動時に config を読み、サービス・リスナー・コマンドを組み立てる。
 */
public final class HorseMasterPlugin extends JavaPlugin {

    private HorseConfig horseConfig;
    private HorseDataStore store;
    private RollService rollService;
    private GrowthService growthService;
    private RideEngine rideEngine;
    private EggService eggService;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        horseConfig = new HorseConfig();
        horseConfig.load(getConfig(), getLogger());

        store = new HorseDataStore(this);
        growthService = new GrowthService(horseConfig, store);
        rollService = new RollService(horseConfig, store, growthService);
        rideEngine = new RideEngine(this, horseConfig, store, growthService);
        // 騎乗中の MOVEMENT_SPEED は RideEngine の毎tick計算だけが書く（設計書 §5.2）。
        // GrowthService からの静止速度書き込みをこの判定で抑止する
        RideEngine engine = rideEngine;
        growthService.setRideActiveCheck(horse -> engine.sessionFor(horse) != null);
        rideEngine.start();
        eggService = new EggService(horseConfig, store, rideEngine, getLogger());

        getServer().getPluginManager().registerEvents(
                new TameListener(horseConfig, rollService, rideEngine), this);
        getServer().getPluginManager().registerEvents(
                new InteractListener(this, horseConfig, store, rollService, growthService, rideEngine,
                        eggService), this);
        getServer().getPluginManager().registerEvents(
                new MountListener(horseConfig, store, rollService, rideEngine), this);
        getServer().getPluginManager().registerEvents(
                new BreedListener(horseConfig, store, rollService), this);
        registerTownRide();

        PluginCommand command = getCommand("horse");
        if (command != null) {
            HorseCommand executor = new HorseCommand(horseConfig, store, rollService, growthService, rideEngine);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        } else {
            getLogger().severe("/horse コマンドが plugin.yml に定義されていません");
        }

        getLogger().info("HorseMaster を有効化しました");
    }

    /**
     * Towny が有効な台でだけ「町の馬に町民以外が乗れない」制限を登録する。
     * Towny のクラスは TownyTownAccess の中だけで参照するので、Towny が無い台では読み込まれない。
     */
    private void registerTownRide() {
        Plugin towny = getServer().getPluginManager().getPlugin("Towny");
        if (towny == null || !towny.isEnabled()) {
            getLogger().info("Towny が無いため、町の馬の騎乗制限は使いません");
            return;
        }
        try {
            getServer().getPluginManager().registerEvents(
                    new TownRideListener(horseConfig, new TownyTownAccess(), getLogger()), this);
            getLogger().info("Towny " + towny.getPluginMeta().getVersion() + " を検出。町の馬の騎乗制限を有効化しました（town-ride.enabled="
                    + horseConfig.townRideEnabled() + "）");
        } catch (LinkageError e) {
            getLogger().warning("Towny の API が想定と違うため、町の馬の騎乗制限を使いません: " + e);
        }
    }

    @Override
    public void onDisable() {
        // 加速途中の遅い値が固定される事故を防ぐため、全騎乗馬の速度を静止値へ戻して flush する
        if (rideEngine != null) {
            rideEngine.shutdown();
        }
        getLogger().info("HorseMaster を無効化しました");
    }

    /** 読み込み済み config。 */
    public HorseConfig horseConfig() {
        return horseConfig;
    }

    /** PDC ストア。 */
    public HorseDataStore store() {
        return store;
    }

    /** ロールサービス。 */
    public RollService rollService() {
        return rollService;
    }

    /** 成長サービス。 */
    public GrowthService growthService() {
        return growthService;
    }

    /** 騎乗エンジン。 */
    public RideEngine rideEngine() {
        return rideEngine;
    }

    /** スポーンエッグ化サービス。 */
    public EggService eggService() {
        return eggService;
    }
}
