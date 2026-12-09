package org.valkyrienskies.mod.compat.sodium;

import org.valkyrienskies.mod.common.VS2ChunkAllocator;

/**
 * Initial GPU buffer size for Sodium 0.5 / Embeddium render regions that hold ship chunks.
 *
 * <p>A render region (8x4x8 sections) allocates its geometry arena (and, on Embeddium, its index arena) at a fixed
 * initial size the moment its first section uploads: 193536 vertices, ~3.9 MB at the compact stride, plus ~0.6 MB of
 * indices. That suits world terrain, where a region fills up. Ships do not share regions (each one is claimed far
 * from the others in the shipyard), so every ship pays that much VRAM, even one of three blocks: 60 small ships
 * hold ~270 MB of mostly empty buffer. Ship regions therefore start at a fraction of it; the arena grows by half its
 * size whenever an upload does not fit, so a big ship ends up the size it needs after a few resizes.
 *
 * <p>Sodium 0.9 suballocates regions from shared buffers, so this is for the legacy generation only.
 */
public final class ShipRegionArenas {
    /** Ship regions start at the default initial capacity divided by this (193536 -> 4032 vertices, ~80 KB). */
    private static final int SHRINK = 48;

    /** Render thread only: true while a ship region's device resources are being constructed. */
    private static boolean creatingShipRegion;

    private ShipRegionArenas() {
    }

    public static boolean isShipRegion(final int chunkX, final int chunkZ) {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(chunkX, chunkZ);
    }

    public static void setCreatingShipRegion(final boolean ship) {
        creatingShipRegion = ship;
    }

    /** The initial capacity, in elements, for an arena Sodium would create with {@code sodiumCapacity}. */
    public static int initialCapacity(final int sodiumCapacity) {
        return creatingShipRegion ? Math.max(1024, sodiumCapacity / SHRINK) : sodiumCapacity;
    }
}
