package com.syatiku.horsemaster.hook;

import java.util.UUID;

import org.bukkit.Location;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;

/**
 * Towny 0.103 系の API による {@link TownAccess} 実装。
 * Towny が有効な台でだけ生成する（このクラスを読むと Towny のクラスが要る）。
 */
public final class TownyTownAccess implements TownAccess {

    @Override
    public Relation relation(UUID playerId, Location location) {
        TownyAPI api = TownyAPI.getInstance();
        Town town = api.getTown(location);
        if (town == null) {
            return Relation.WILDERNESS;
        }
        Resident resident = api.getResident(playerId);
        Town playerTown = resident == null ? null : resident.getTownOrNull();
        if (playerTown == null) {
            return Relation.OUTSIDER;
        }
        if (playerTown.getUUID().equals(town.getUUID())) {
            return Relation.RESIDENT;
        }
        Nation nation = town.getNationOrNull();
        Nation playerNation = playerTown.getNationOrNull();
        if (nation != null && playerNation != null && nation.getUUID().equals(playerNation.getUUID())) {
            return Relation.SAME_NATION;
        }
        return Relation.OUTSIDER;
    }
}
