package org.valkyrienskies.mod.common.world;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import net.minecraft.world.level.ChunkPos;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;

/** Orders ready terrain columns: dynamic-ship critical columns first, then shipyard columns, then nearest-first. */
public final class TerrainIngestionPlanner<T> {
    public static final double SHIP_LOOKAHEAD_SECONDS = 1.0;
    public static final double SHIP_LOOKAHEAD_MARGIN = 16.0;

    private static final int OLDEST_FIRST_INTERVAL = 8;

    public record Ready<T>(long position, T payload, int priority, double distance) {}

    private static final int REGION_WIDTH = 32;
    private static final int HARD_CAP = 4096;
    private static final Comparator<Ready<?>> ORDER = Comparator.comparingInt((Ready<?> r) -> r.priority())
        .thenComparingDouble(Ready::distance).thenComparingLong(Ready::position);
    private final PriorityQueue<Ready<T>> ready = new PriorityQueue<>(ORDER);
    private final PriorityQueue<Ready<T>> criticalReady = new PriorityQueue<>(ORDER);
    private final LongOpenHashSet spatialHits = new LongOpenHashSet();
    private final LongArrayList retry = new LongArrayList();
    private int nextRegion;
    private double[] focusRegions = new double[16];
    private int focusRegionCount;
    private double[] criticalRegions = new double[16];
    private double[] hulls = new double[16];
    private int criticalRegionCount;

    public void addPiece(final ShipPhysicalPiece piece, final Matrix4dc worldToShip, final Vector3dc velocity,
        final boolean dynamic) {
        final var bounds = piece.getWorldBounds();
        final Vector3d pieceVelocity = worldToShip.transformDirection(velocity, new Vector3d());
        piece.getShipToWorld().transformDirection(pieceVelocity);
        addShip(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ(), pieceVelocity.x, pieceVelocity.z, dynamic);
    }

    public void addShip(final double minX, final double minZ, final double maxX, final double maxZ,
        final double velocityX, final double velocityZ, final boolean dynamic) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)) {
            return;
        }
        focusRegions = addRegion(focusRegions, focusRegionCount++, minX, minZ, maxX, maxZ);
        if (!dynamic) return;
        final double lookX = Double.isFinite(velocityX) ? velocityX * SHIP_LOOKAHEAD_SECONDS : 0.0;
        final double lookZ = Double.isFinite(velocityZ) ? velocityZ * SHIP_LOOKAHEAD_SECONDS : 0.0;
        hulls = addRegion(hulls, criticalRegionCount, minX, minZ, maxX, maxZ);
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

    public void plan(final LongLinkedOpenHashSet candidates, final LongPredicate valid, final LongFunction<T> lookup,
        final LongPredicate shipyard, final long tick, final int floor, final long budget, final LongSupplier elapsed) {
        if (candidates.isEmpty()) return;
        final long oldest = candidates.firstLong();
        final boolean reserveOldest = tick % OLDEST_FIRST_INTERVAL == 0;
        int probes = 0;
        for (int n = 0; n < criticalRegionCount; n++) {
            if (probes >= HARD_CAP || (n > 0 && elapsed.getAsLong() >= budget / 2)) break;
            final int i = (nextRegion % criticalRegionCount) * 4;
            nextRegion = (i / 4 + 1) % criticalRegionCount;
            final int x0 = chunkCoord(criticalRegions[i]);
            final int z0 = chunkCoord(criticalRegions[i + 1]);
            final int x1 = chunkCoord(Math.nextDown(criticalRegions[i + 2]));
            final int z1 = chunkCoord(Math.nextDown(criticalRegions[i + 3]));
            final int centerX = chunkCoord((hulls[i] + hulls[i + 2]) * 0.5);
            final int centerZ = chunkCoord((hulls[i + 1] + hulls[i + 3]) * 0.5);
            final int width = (int) Math.min(REGION_WIDTH, (long) x1 - x0 + 1);
            final int depth = (int) Math.min(REGION_WIDTH, (long) z1 - z0 + 1);
            final int limit = Math.min(width * depth, HARD_CAP - probes);
            for (int j = 0; j < limit; j++) {
                if (j > 0 && j % 64 == 0 && elapsed.getAsLong() >= budget / 2) break;
                final int x = fromCenter(j / depth, centerX, x0, x1);
                final int z = fromCenter(j % depth, centerZ, z0, z1);
                final long pos = ChunkPos.asLong(x, z);
                probes++;
                if (!candidates.contains(pos) || spatialHits.contains(pos) || !valid.test(pos)) continue;
                final T chunk = lookup.apply(pos);
                if (chunk != null) {
                    spatialHits.add(pos);
                    addReady(pos, chunk, shipyard.test(pos), reserveOldest && pos == oldest);
                }
            }
        }

        final int probeLimit = Math.min(HARD_CAP, Math.max(256, floor * 4));
        final var it = candidates.iterator();
        for (int n = 0; n < probeLimit && it.hasNext(); n++) {
            if (n > 0 && ready.size() >= floor && elapsed.getAsLong() >= budget / 2) break;
            final long pos = it.nextLong();
            if (!valid.test(pos)) {
                it.remove();
            } else if (!spatialHits.contains(pos)) {
                final T chunk = lookup.apply(pos);
                if (chunk == null) {
                    it.remove();
                    retry.add(pos);
                } else {
                    addReady(pos, chunk, shipyard.test(pos), reserveOldest && pos == oldest);
                }
            }
        }
        candidates.addAll(retry);
        retry.clear();
        spatialHits.clear();
    }

    private static int chunkCoord(final double coordinate) {
        return (int) Math.floor(coordinate / 16);
    }

    private static int fromCenter(final int index, final int center, final int min, final int max) {
        final long left = (long) center - min;
        final long right = (long) max - center;
        final long paired = Math.min(left, right);
        if (index <= 2 * paired) return center + (index % 2 == 0 ? index / 2 : -(index + 1) / 2);
        return (int) (left > right ? center - (index - paired) : center + (index - paired));
    }

    void addReady(final long position, final T payload, final boolean shipyard, final boolean oldest) {
        final int x = ChunkPos.getX(position);
        final int z = ChunkPos.getZ(position);
        final double critical = shipyard ? Double.POSITIVE_INFINITY : criticalDistanceSq(x, z);
        final int priority = oldest ? -1 : Double.isFinite(critical) ? 0 : shipyard ? 1 : 2;
        (priority == 0 ? criticalReady : ready).add(new Ready<>(position, payload, priority,
            priority == 2 ? focusDistanceSq(x, z) : critical));
    }

    public int size() {
        return ready.size() + criticalReady.size();
    }

    public Ready<T> next(final int loaded, final int ordinaryLoaded, final int floor, final long elapsed,
        final long budget) {
        if (size() == 0 || loaded >= HARD_CAP) return null;
        if (!ready.isEmpty() && ready.element().priority() == -1) return ready.remove();
        if (!criticalReady.isEmpty() && (loaded == ordinaryLoaded || elapsed < budget * 2)) return criticalReady.remove();
        if (!ready.isEmpty() && (ordinaryLoaded < floor || elapsed < budget)) return ready.remove();
        return loaded < floor && !criticalReady.isEmpty() ? criticalReady.remove() : null;
    }

    public boolean intersectsCritical(final int x, final int z) {
        return Double.isFinite(criticalDistanceSq(x, z));
    }

    private double criticalDistanceSq(final int chunkX, final int chunkZ) {
        final double minX = chunkX << 4;
        final double minZ = chunkZ << 4;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < criticalRegionCount * 4; i += 4) {
            if (minX < criticalRegions[i + 2] && minX + 16 > criticalRegions[i]
                && minZ < criticalRegions[i + 3] && minZ + 16 > criticalRegions[i + 1]) {
                best = Math.min(best, distanceSq(hulls, i, minX, minZ));
            }
        }
        return best;
    }

    public double focusDistanceSq(final int chunkX, final int chunkZ) {
        final double minX = chunkX << 4;
        final double minZ = chunkZ << 4;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < focusRegionCount * 4; i += 4) {
            best = Math.min(best, distanceSq(focusRegions, i, minX, minZ));
        }
        return best;
    }

    private static double distanceSq(final double[] regions, final int i, final double x, final double z) {
        final double dx = Math.max(0.0, Math.max(regions[i] - (x + 16), x - regions[i + 2]));
        final double dz = Math.max(0.0, Math.max(regions[i + 1] - (z + 16), z - regions[i + 3]));
        return dx * dx + dz * dz;
    }

    public void clear() {
        ready.clear();
        criticalReady.clear();
        focusRegionCount = 0;
        criticalRegionCount = 0;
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
