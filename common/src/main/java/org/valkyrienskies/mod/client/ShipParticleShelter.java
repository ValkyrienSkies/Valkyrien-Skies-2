package org.valkyrienskies.mod.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.stream.LongStream;
import net.minecraft.Util;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;

/**
 * How much a ship's blocks shelter a carried particle from the wind of the ship's motion, from 0 (open air) to 1.
 * A particle is sheltered by the nearest motion-blocking block upwind and fully when it
 * sits against a block's windward face. Each ship keeps a mask of its motion-blocking blocks, one bit per cell,
 * rebuilt when its blocks or bounds change.
 */
public final class ShipParticleShelter {
    private ShipParticleShelter() {}

    private static final long[] FULL = LongStream.generate(() -> -1L).limit(64).toArray();

    private record ShelterMask(int sectionX, int sectionY, int sectionZ, int width, int height, int depth, long[][] bricks) {
        boolean blocks(final int x, final int y, final int z) {
            final int sx = (x >> 4) - sectionX, sy = (y >> 4) - sectionY, sz = (z >> 4) - sectionZ;
            if (sx < 0 || sy < 0 || sz < 0 || sx >= width || sy >= height || sz >= depth) {
                return false;
            }
            final long[] brick = bricks[(sx * height + sy) * depth + sz];
            final int i = (y & 15) << 8 | (z & 15) << 4 | x & 15;
            return brick != null && (brick[i >> 6] >>> i & 1) != 0;
        }
    }

    private static final class Entry {
        ShelterMask mask;
        AABBic box;
        CompletableFuture<ShelterMask> building;
        boolean dirty = true;
    }

    private static final Long2ObjectOpenHashMap<Entry> SHIPS = new Long2ObjectOpenHashMap<>();
    private static WeakReference<ClientLevel> shipsLevel = new WeakReference<>(null);
    private static final Vector3d ALONG = new Vector3d();

    public static void invalidate(final long shipId) {
        final Entry entry = SHIPS.get(shipId);
        if (entry != null) {
            entry.dirty = true;
        }
    }

    public static void prune(final ClientLevel level) {
        if (shipsLevel.get() != level) {
            SHIPS.clear();
            shipsLevel = new WeakReference<>(level);
            return;
        }
        final var loadedShips = VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips();
        SHIPS.keySet().removeIf(id -> loadedShips.getById(id) == null);
    }

    public static float at(final ClientLevel level, final ClientShip ship, final Matrix4dc toShip, final Vector3dc local,
        final Vector3dc velocity) {
        final int reach = VSGameConfig.CLIENT.getPerformance().getParticleShelterReach();
        if (reach == 0) {
            return 0f;
        }
        final ShelterMask mask = mask(level, ship);
        if (mask == null) {
            return 0f;
        }
        final Vector3d along = toShip.transformDirection(ALONG.set(velocity)).normalize();
        if (march(mask, local, -along.x, -along.y, -along.z, 1, Double.MAX_VALUE) >= 0) {
            return 1f;
        }
        final double entry = march(mask, local, along.x, along.y, along.z, Integer.MAX_VALUE, reach);
        // Measured to the blocking cell's centre
        return entry < 0 ? 0f : (float) Math.min(1.0, Math.exp((0.5 - entry) / reach));
    }

    private static double march(final ShelterMask mask, final Vector3dc p, final double ux, final double uy, final double uz,
        final int cells, final double limit) {
        int x = Mth.floor(p.x()), y = Mth.floor(p.y()), z = Mth.floor(p.z());
        final int stepX = ux > 0 ? 1 : -1, stepY = uy > 0 ? 1 : -1, stepZ = uz > 0 ? 1 : -1;
        final double deltaX = Math.abs(1 / ux), deltaY = Math.abs(1 / uy), deltaZ = Math.abs(1 / uz);
        double nextX = ux == 0 ? Double.POSITIVE_INFINITY : (ux > 0 ? x + 1 - p.x() : p.x() - x) * deltaX;
        double nextY = uy == 0 ? Double.POSITIVE_INFINITY : (uy > 0 ? y + 1 - p.y() : p.y() - y) * deltaY;
        double nextZ = uz == 0 ? Double.POSITIVE_INFINITY : (uz > 0 ? z + 1 - p.z() : p.z() - z) * deltaZ;
        for (int crossed = 0; crossed < cells; crossed++) {
            final double t;
            if (nextX <= nextY && nextX <= nextZ) {
                t = nextX;
                x += stepX;
                nextX += deltaX;
            } else if (nextY <= nextZ) {
                t = nextY;
                y += stepY;
                nextY += deltaY;
            } else {
                t = nextZ;
                z += stepZ;
                nextZ += deltaZ;
            }
            if (!(t <= limit)) {
                return -1;
            }
            if (mask.blocks(x, y, z)) {
                return t;
            }
        }
        return -1;
    }

    private static ShelterMask mask(final ClientLevel level, final ClientShip ship) {
        final Entry entry = SHIPS.computeIfAbsent(ship.getId(), id -> new Entry());
        if (entry.building != null && entry.building.isDone()) {
            entry.mask = entry.building.join();
            entry.building = null;
        }
        final AABBic box = ship.getShipAABB();
        if (!Objects.equals(box, entry.box)) {
            entry.dirty = true;
        }
        if (entry.dirty && entry.building == null) {
            entry.dirty = false;
            entry.box = box;
            entry.building = build(level, box);
        }
        return entry.mask;
    }

    private static CompletableFuture<ShelterMask> build(final ClientLevel level, final AABBic box) {
        if (box == null) {
            return CompletableFuture.completedFuture(null);
        }
        final int sectionX = box.minX() >> 4, sectionY = box.minY() >> 4, sectionZ = box.minZ() >> 4;
        final int width = (box.maxX() - 1 >> 4) - sectionX + 1, height = (box.maxY() - 1 >> 4) - sectionY + 1, depth = (box.maxZ() - 1 >> 4) - sectionZ + 1;
        final List<PalettedContainer<BlockState>> states = new ArrayList<>(Collections.nCopies(width * height * depth, null));
        final long[][] bricks = new long[states.size()][];
        for (int sx = 0; sx < width; sx++) {
            for (int sz = 0; sz < depth; sz++) {
                final LevelChunk chunk = level.getChunkSource().getChunk(sectionX + sx, sectionZ + sz, false);
                if (chunk == null) {
                    continue;
                }
                for (int sy = 0; sy < height; sy++) {
                    final LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY + sy));
                    final int index = (sx * height + sy) * depth + sz;
                    if (section.hasOnlyAir() || !section.maybeHas(BlockState::blocksMotion)) {
                        continue;
                    }
                    if (section.maybeHas(state -> !state.blocksMotion())) {
                        states.set(index, section.getStates().copy());
                    } else {
                        bricks[index] = FULL;
                    }
                }
            }
        }
        return CompletableFuture.supplyAsync(() -> {
            for (int s = 0; s < states.size(); s++) {
                if (states.get(s) == null) {
                    continue;
                }
                bricks[s] = new long[64];
                for (int i = 0; i < 4096; i++) {
                    if (states.get(s).get(i & 15, i >> 8, i >> 4 & 15).blocksMotion()) {
                        bricks[s][i >> 6] |= 1L << i;
                    }
                }
            }
            return new ShelterMask(sectionX, sectionY, sectionZ, width, height, depth, bricks);
        }, Util.backgroundExecutor());
    }
}
