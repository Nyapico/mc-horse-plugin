package com.syatiku.horsemaster.listener;

import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.service.RideEngine;
import com.syatiku.horsemaster.service.RollService;
import com.syatiku.horsemaster.store.HorseDataStore;

/**
 * 騎乗・降車に応じた RideEngine のセッション登録／解除（設計書 §6.6 / §9）。
 */
public final class MountListener implements Listener {

    private final HorseConfig config;
    private final HorseDataStore store;
    private final RollService rollService;
    private final RideEngine rideEngine;

    /**
     * @param config config
     * @param store PDC ストア
     * @param rollService レガシー馬の取り込みに使う
     * @param rideEngine 騎乗エンジン
     */
    public MountListener(HorseConfig config, HorseDataStore store,
            RollService rollService, RideEngine rideEngine) {
        this.config = config;
        this.store = store;
        this.rollService = rollService;
        this.rideEngine = rideEngine;
    }

    /**
     * 騎乗開始。レガシー馬（導入前からなついている個体）はここで取り込む。
     *
     * @param event 騎乗イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        if (!(event.getEntity() instanceof Player rider)) {
            return;
        }
        if (!(event.getMount() instanceof AbstractHorse horse)) {
            return;
        }
        if (!config.isTargetType(horse)) {
            return;
        }
        if (!store.isManaged(horse)) {
            if (!horse.isTamed()) {
                return;
            }
            rollService.rollIfUnmanaged(horse);
        }
        rideEngine.beginRide(horse, rider);
    }

    /**
     * 降車。速度復元と PDC flush を行う。
     *
     * @param event 降車イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        if (!(event.getDismounted() instanceof AbstractHorse horse)) {
            return;
        }
        rideEngine.endRide(horse, true);
    }

    /**
     * 切断。降車と同じ扱いにする。
     *
     * @param event 切断イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        rideEngine.endRideByRider(event.getPlayer().getUniqueId(), true);
    }

    /**
     * 馬の死亡。PDC はエンティティ消滅に任せるので flush しない。
     *
     * @param event 死亡イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof AbstractHorse horse) {
            rideEngine.endRide(horse, false);
        }
    }
}
