package com.syatiku.horsemaster.hook;

import java.util.UUID;

import org.bukkit.Location;

/**
 * 町（Towny）への問い合わせ口。Towny のクラスはこの実装の中だけに閉じ込め、
 * Towny が無い台でもプラグイン本体が読み込めるようにする。
 */
public interface TownAccess {

    /** ある位置に対するプレイヤーの立場。 */
    enum Relation {
        /** 町の外（荒野・Towny が無効のワールド）。 */
        WILDERNESS,
        /** その町の町民。 */
        RESIDENT,
        /** 町民ではないが、その町と同じ国に属する町の町民。 */
        SAME_NATION,
        /** それ以外。 */
        OUTSIDER
    }

    /**
     * @param playerId プレイヤー
     * @param location 判定する位置（馬のいる位置）
     * @return 立場
     */
    Relation relation(UUID playerId, Location location);
}
