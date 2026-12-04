package org.valkyrienskies.mod.common.world;

import java.util.Arrays;
import net.minecraft.world.level.ChunkPos;

/** Orders ready terrain columns: dynamic-ship critical columns first, then shipyard columns, then nearest-first. */
public final class TerrainIngestionPlanner<T> {
    public static final double SHIP_LOOKAHEAD_SECONDS = 1.0;
    public static final double SHIP_LOOKAHEAD_MARGIN = 16.0;

    private static final double CRITICAL_KEY = -2.0;
    private static final double SHIPYARD_KEY = -1.0;

    private double[] focusRegions = new double[16];
    private int focusRegionCount;
    private double[] criticalRegions = new double[16];
    private int criticalRegionCount;

    private long[] positions = new long[64];
    private Object[] payloads = new Object[64];
    private double[] keys = new double[64];
    private int size;

    public void addShip(final double minX, final double minZ, final double maxX, final double maxZ,
        final double velocityX, final double velocityZ, final boolean dynamic) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)) {
            return;
        }
        focusRegions = addRegion(focusRegions, focusRegionCount++, minX, minZ, maxX, maxZ);
        if (!dynamic) return;
        final double lookX = Double.isFinite(velocityX) ? velocityX * SHIP_LOOKAHEAD_SECONDS : 0.0;
        final double lookZ = Double.isFinite(velocityZ) ? velocityZ * SHIP_LOOKAHEAD_SECONDS : 0.0;
        criticalRegions = addRegion(criticalRegions, criticalRegionCount++,
            Math.min(minX, minX + lookX) - SHIP_LOOKAHEAD_MARGIN,
            Math.min(minZ, minZ + lookZ) - SHIP_LOOKAHEAD_MARGIN,
            Math.max(maxX, maxX + lookX) + SHIP_LOOKAHEAD_MARGIN,
            Math.max(maxZ, maxZ + lookZ) + SHIP_LOOKAHEAD_MARGIN);
    }

    public void addPlayer(final double x, final double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) return;
        focusRegions = addRegion(focusRegions, focusRegionCount++, x, z, x, z);
    }

    public void addReady(final long chunkPos, final T payload, final boolean shipyard) {
        if (size == positions.length) {
            final int capacity = size * 2;
            positions = Arrays.copyOf(positions, capacity);
            payloads = Arrays.copyOf(payloads, capacity);
            keys = Arrays.copyOf(keys, capacity);
        }
        positions[size] = chunkPos;
        payloads[size] = payload;
        keys[size] = shipyard ? SHIPYARD_KEY : Double.NaN;
        size++;
    }

    public void plan() {
        for (int i = 0; i < size; i++) {
            if (keys[i] == SHIPYARD_KEY) continue;
            final int chunkX = ChunkPos.getX(positions[i]);
            final int chunkZ = ChunkPos.getZ(positions[i]);
            keys[i] = intersectsCritical(chunkX, chunkZ) ? CRITICAL_KEY : focusDistanceSq(chunkX, chunkZ);
        }
        if (size > 1) {
            it.unimi.dsi.fastutil.Arrays.quickSort(0, size, (a, b) -> Double.compare(keys[a], keys[b]), this::swap);
        }
    }

    public int size() {
        return size;
    }

    public long position(final int index) {
        return positions[index];
    }

    @SuppressWarnings("unchecked")
    public T payload(final int index) {
        return (T) payloads[index];
    }

    public boolean isCritical(final int index) {
        return keys[index] == CRITICAL_KEY;
    }

    public boolean intersectsCritical(final int chunkX, final int chunkZ) {
        final double minX = chunkX << 4;
        final double minZ = chunkZ << 4;
        for (int i = 0; i < criticalRegionCount * 4; i += 4) {
            if (minX < criticalRegions[i + 2] && minX + 16 > criticalRegions[i]
                && minZ < criticalRegions[i + 3] && minZ + 16 > criticalRegions[i + 1]) {
                return true;
            }
        }
        return false;
    }

    public double focusDistanceSq(final int chunkX, final int chunkZ) {
        final double minX = chunkX << 4;
        final double minZ = chunkZ << 4;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < focusRegionCount * 4; i += 4) {
            final double dx = Math.max(0.0, Math.max(focusRegions[i] - (minX + 16), minX - focusRegions[i + 2]));
            final double dz = Math.max(0.0, Math.max(focusRegions[i + 1] - (minZ + 16), minZ - focusRegions[i + 3]));
            best = Math.min(best, dx * dx + dz * dz);
        }
        return best;
    }

    public void clear() {
        Arrays.fill(payloads, 0, size, null);
        size = 0;
        focusRegionCount = 0;
        criticalRegionCount = 0;
    }

    private void swap(final int a, final int b) {
        final long position = positions[a];
        positions[a] = positions[b];
        positions[b] = position;
        final Object payload = payloads[a];
        payloads[a] = payloads[b];
        payloads[b] = payload;
        final double key = keys[a];
        keys[a] = keys[b];
        keys[b] = key;
    }

    private static double[] addRegion(double[] regions, final int index, final double minX, final double minZ,
        final double maxX, final double maxZ) {
        if ((index + 1) * 4 > regions.length) {
            regions = Arrays.copyOf(regions, regions.length * 2);
        }
        regions[index * 4] = minX;
        regions[index * 4 + 1] = minZ;
        regions[index * 4 + 2] = maxX;
        regions[index * 4 + 3] = maxZ;
        return regions;
    }
}
