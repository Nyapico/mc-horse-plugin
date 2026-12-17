package com.syatiku.horsemaster.listener;

import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityEnterLoveModeEvent;

import com.syatiku.horsemaster.config.HorseConfig;
import com.syatiku.horsemaster.service.RollService;
import com.syatiku.horsemaster.store.HorseDataStore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 繁殖で産まれた子馬をロールする（設計書 §3.3）。
 *
 * <p>両親とも managed なら遺伝、片方でも未管理なら野良ロール。子馬はまだ tame されていないが
 * ここで即 managed にするので、後で tame されても冪等性で二重ロールにならない。</p>
 *
 * <p>あわせて、飼い主にハサミを使われた馬（sterile）の繁殖を止める。売買した馬が
 * 増やされないようにするための機能で、ラブモード突入と繁殖成立の両方で弾く。</p>
 */
public final class BreedListener implements Listener {

    private final HorseConfig config;
    private final HorseDataStore store;
    private final RollService rollService;

    /**
     * @param config config
     * @param store PDC ストア（sterile 判定に使う）
     * @param rollService ロール処理
     */
    public BreedListener(HorseConfig config, HorseDataStore store, RollService rollService) {
        this.config = config;
        this.store = store;
        this.rollService = rollService;
    }

    /**
     * 繁殖不可の馬がラブモードに入るのを止める。
     *
     * <p>ここで止めるのが本命。EntityBreedEvent まで待つと相方だけがラブモードに残る。</p>
     *
     * @param event ラブモード突入イベント
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnterLoveMode(EntityEnterLoveModeEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse horse)) {
            return;
        }
        if (!config.isTargetType(horse) || !store.isSterile(horse)) {
            return;
        }
        event.setCancelled(true);
        HumanEntity human = event.getHumanEntity();
        if (human instanceof Player player) {
            // 餌はバニラ側で既に消費されている。理由が分からないと何度も与えてしまうので必ず伝える
            player.sendActionBar(Component.text("この馬は繁殖できません。", NamedTextColor.RED));
        }
    }

    /**
     * 繁殖不可の馬が親になる繁殖を止める。
     *
     * <p>ラブモードを経由しない経路（他プラグインが直接 breed させる等）に対する保険。</p>
     *
     * @param event 繁殖イベント
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreedAttempt(EntityBreedEvent event) {
        if (isSterileHorse(event.getMother()) || isSterileHorse(event.getFather())) {
            event.setCancelled(true);
        }
    }

    /** 管理対象の馬で、かつ繁殖不可の印が付いているか。 */
    private boolean isSterileHorse(LivingEntity entity) {
        AbstractHorse horse = asHorse(entity);
        return horse != null && store.isSterile(horse);
    }

    /**
     * 繁殖成立時に子をロールする。
     *
     * @param event 繁殖イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse child)) {
            return;
        }
        if (!config.isTargetType(child)) {
            return;
        }
        // 将来ラバ等を対象にする場合、種別ごとの繁殖可否の分岐はここに置く
        rollService.rollBred(child, asHorse(event.getMother()), asHorse(event.getFather()));
    }

    /** 親が管理対象の馬なら返す。それ以外（別種・null）は null＝未管理扱い。 */
    private AbstractHorse asHorse(LivingEntity entity) {
        if (entity instanceof AbstractHorse horse && config.isTargetType(horse)) {
            return horse;
        }
        return null;
    }
}
