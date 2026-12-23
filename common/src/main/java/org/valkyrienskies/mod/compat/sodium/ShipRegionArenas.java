package org.valkyrienskies.mod.compat.sodium;

import java.util.function.Supplier;
import me.jellysquid.mods.sodium.client.gl.arena.GlBufferArena;
import me.jellysquid.mods.sodium.client.gl.arena.staging.StagingBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;

/**
 * Where Sodium 0.5 / Embeddium render regions that hold ship chunks keep their vertices: all in one buffer, so that
 * {@link ShipIndirectDraw} can draw many ships in one call.
 *
 * <p>Sodium gives each render region (8x4x8 sections) a buffer of its own, starting at 193536 vertices, ~3.9 MB at the
 * compact stride, plus ~0.6 MB of indices on Embeddium. That suits world terrain, where a region fills up. Ships do not
 * share regions (each one is claimed far from the others in the shipyard), so every ship had a buffer to itself, even one
 * of three blocks: 60 small ships held ~270 MB, mostly empty. The vertex buffer is now one for all of them, and grows as
 * they need. Embeddium's index buffers, which only sorted translucent quads use, stay per region and start small.
 *
 * <p>A buffer that grows moves what is in it, and with it every region's draw offsets, so all ship regions are refreshed
 * together ({@link #refreshAll}).
 *
 * <p>Sodium 0.9 suballocates regions from shared buffers, so this is for the legacy generation only.
 */
public final class ShipRegionArenas {
    /** Ship regions' index buffers start at the default initial capacity divided by this. */
    private static final int SHRINK = 48;

    /** Render thread only: true while a ship region's device resources are being constructed. */
    private static boolean creatingShipRegion;

    /** The vertex buffer of all ship regions, and the staging buffer it was made with, which has the same owner. */
    private static @Nullable GlBufferArena shared;
    private static @Nullable StagingBuffer sharedStaging;

    private ShipRegionArenas() {
    }

    public static boolean isShipRegion(final int chunkX, final int chunkZ) {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(chunkX, chunkZ);
    }

    public static void setCreatingShipRegion(final boolean ship) {
        creatingShipRegion = ship;
    }

    public static boolean isCreatingShipRegion() {
        return creatingShipRegion;
    }

    /** The initial capacity, in elements, for an arena Sodium would create with {@code sodiumCapacity}. */
    public static int initialCapacity(final int sodiumCapacity) {
        return creatingShipRegion ? Math.max(1024, sodiumCapacity / SHRINK) : sodiumCapacity;
    }

    /** The ship regions' vertex buffer, made with {@code create} the first time a region of this renderer asks. */
    public static GlBufferArena shared(final StagingBuffer staging, final Supplier<GlBufferArena> create) {
        if (shared == null || sharedStaging != staging) {
            if (shared != null) throw new IllegalStateException("Ship vertices of a renderer that was not deleted");
            shared = create.get();
            sharedStaging = staging;
        }
        return shared;
    }

    public static boolean isShared(final GlBufferArena arena) {
        return arena == shared;
    }

    /** Has every ship region work its draw offsets out again, after the shared buffer moved. */
    public static void refreshAll(final Iterable<RenderRegion> regions, final CommandList commandList) {
        for (final RenderRegion region : regions) {
            if (region.getResources() != null && isShared(region.getResources().getGeometryArena())) region.refresh(commandList);
        }
    }

    /** With the renderer whose staging buffer this is, after its regions have let go of theirs. */
    public static void deleteShared(final StagingBuffer staging, final CommandList commandList) {
        if (shared == null || sharedStaging != staging) return;
        shared.delete(commandList);
        shared = null;
        sharedStaging = null;
    }
}
