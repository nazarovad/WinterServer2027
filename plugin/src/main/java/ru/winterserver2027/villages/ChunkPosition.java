package ru.winterserver2027.villages;

import org.bukkit.Location;

import java.util.UUID;

record ChunkPosition(UUID worldId, int x, int z) {
    static final int SIZE = 16;

    static ChunkPosition at(Location location) {
        return new ChunkPosition(
            location.getWorld().getUID(),
            Math.floorDiv(location.getBlockX(), SIZE),
            Math.floorDiv(location.getBlockZ(), SIZE)
        );
    }

    int minX() {
        return x * SIZE;
    }

    int minZ() {
        return z * SIZE;
    }

    boolean sharesEdgeWith(ChunkPosition other) {
        return worldId.equals(other.worldId)
            && Math.abs(x - other.x) + Math.abs(z - other.z) == 1;
    }
}
