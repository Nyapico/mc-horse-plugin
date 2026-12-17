package com.syatiku.horsemaster.listener;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.hook.TownAccess;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 町の中にいる馬に、その町の町民以外が乗れないようにする。
 * 止めるのは乗る瞬間（{@link EntityMountEvent}）だけで、乗ったまま町へ入った人は降ろさない。
 * Towny が有効な台でだけ登録する。
 */
public final class TownRideListener implements Listener {

    /** 町民でなくても町の馬に乗れる権限。 */
    public static final String BYPASS_PERMISSION = "horsemaster.townride.bypass";

    private final HorseConfig config;
    private final TownAccess towns;
    private final Logger logger;
    private final Map<UUID, Long> lastNotified = new HashMap<>();
    private boolean lookupFailureLogged;

    /**
     * @param config config
     * @param towns 町への問い合わせ口
     * @param logger 問い合わせ失敗の記録用
     */
    public TownRideListener(HorseConfig config, TownAccess towns, Logger logger) {
        this.config = config;
        this.towns = towns;
        this.logger = logger;
    }

    /**
     * 騎乗の直前。MountListener（MONITOR / ignoreCancelled）より先に走り、
     * ここで取り消すと騎乗セッションも始まらない。
     *
     * @param event 騎乗イベント
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        if (!config.townRideEnabled()) {
            return;
        }
        if (!(event.getEntity() instanceof Player rider)) {
            return;
        }
        if (!(event.getMount() instanceof AbstractHorse horse)) {
            return;
        }
        if (horse instanceof Llama && !config.townRideIncludeLlama()) {
            return;
        }
        if (config.townRideBypassPermission() && rider.hasPermission(BYPASS_PERMISSION)) {
            return;
        }
        if (config.townRideAllowOwner() && rider.getUniqueId().equals(horse.getOwnerUniqueId())) {
            return;
        }

        TownAccess.Relation relation;
        try {
            relation = towns.relation(rider.getUniqueId(), horse.getLocation());
        } catch (RuntimeException | LinkageError e) {
            // 町を引けないときは今までどおり乗せる（騎乗そのものを壊さない）
            if (!lookupFailureLogged) {
                lookupFailureLogged = true;
                logger.log(Level.WARNING, "Towny から町を引けなかったため、町の馬の騎乗制限を素通しします", e);
            }
            return;
        }

        switch (relation) {
            case WILDERNESS, RESIDENT -> {
                return;
            }
            case SAME_NATION -> {
                if (config.townRideAllowNation()) {
                    return;
                }
            }
            case OUTSIDER -> {
            }
        }

        event.setCancelled(true);
        notifyDenied(rider);
    }

    /**
     * 切断時に通知間隔の記録を捨てる。
     *
     * @param event 切断イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        lastNotified.remove(event.getPlayer().getUniqueId());
    }

    private void notifyDenied(Player player) {
        String message = config.townRideMessage();
        if (message.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastNotified.get(player.getUniqueId());
        if (last != null && now - last < config.townRideMessageCooldownMillis()) {
            return;
        }
        lastNotified.put(player.getUniqueId(), now);
        player.sendActionBar(Component.text(message, NamedTextColor.RED));
    }
}
