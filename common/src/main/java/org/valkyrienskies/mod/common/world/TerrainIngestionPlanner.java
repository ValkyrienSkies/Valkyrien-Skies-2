package org.valkyrienskies.mod.common.world;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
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

    private final PriorityQueue<Ready<T>> ready = new PriorityQueue<>(Comparator
        .comparingInt(Ready<T>::priority).thenComparingDouble(Ready::distance).thenComparingLong(Ready::position));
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

    public void addReady(final long position, final T payload, final boolean shipyard, final long tick) {
        final int x = ChunkPos.getX(position);
        final int z = ChunkPos.getZ(position);
        final double critical = shipyard ? Double.POSITIVE_INFINITY : criticalDistanceSq(x, z);
        final boolean oldest = ready.isEmpty() && tick % OLDEST_FIRST_INTERVAL == 0;
        final int priority = oldest ? -1 : Double.isFinite(critical) ? 0 : shipyard ? 1 : 2;
        ready.add(new Ready<>(position, payload, priority, priority == 2 ? focusDistanceSq(x, z) : critical));
    }

    public int size() {
        return ready.size();
    }

    public Ready<T> poll() {
        return ready.remove();
    }

    public static boolean hasBudget(final int loaded, final int floor, final long elapsed, final long budget) {
        return loaded < floor || elapsed < budget;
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
