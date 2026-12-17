package com.syatiku.horsemaster.listener;

import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTameEvent;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.service.RideEngine;
import com.syatiku.horsemaster.service.RollService;

/**
 * なつかせた瞬間に野良ロールする（設計書 §3.1）。
 */
public final class TameListener implements Listener {

    private final HorseConfig config;
    private final RollService rollService;
    private final RideEngine rideEngine;

    /**
     * @param config config
     * @param rollService ロール処理
     * @param rideEngine 騎乗エンジン
     */
    public TameListener(HorseConfig config, RollService rollService, RideEngine rideEngine) {
        this.config = config;
        this.rollService = rollService;
        this.rideEngine = rideEngine;
    }

    /**
     * なつかせ成立時にロールする。managed 済みなら RollService 側で弾かれる（冪等）。
     *
     * @param event tame イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse horse)) {
            return;
        }
        if (!config.isTargetType(horse)) {
            return;
        }
        rollService.rollIfUnmanaged(horse);
        // バニラの調教は「乗ったまま tame 成立」なので、EntityMountEvent の時点ではまだ未管理。
        // ここで乗っているプレイヤーを拾わないと、降りて乗り直すまで騎乗エンジンが動かない
        for (Entity passenger : horse.getPassengers()) {
            if (passenger instanceof Player rider) {
                rideEngine.beginRide(horse, rider);
                break;
            }
        }
    }
}
