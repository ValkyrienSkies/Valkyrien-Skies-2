package org.valkyrienskies.mod.compat.sodium.shader;

import java.util.ArrayList;
import java.util.List;

/**
 * Which ships get something there is only so much of. The nearest to the camera do, and the last of them only in part: from
 * all of it down to none where the first one is that no longer fits. So a ship that goes over the limit has already
 * faded out, everywhere at once, and nothing shows when it goes.
 */
public final class VsShipBudget {
    /** Sections of 16 blocks the light flood covers, bounding its working buffers at roughly 41 MB. */
    static final long SECTIONS = 512;
    /** Cells of all ships' own light and shade together (VsShipShade), a byte each. */
    static final long CELLS = 1L << 25;
    /** Texels of ships' blocks for AO, 128 blocks and 16 bytes each (VsShipOccluderList). */
    static final long TEXELS = 1L << 21;

    /**
     * How many sections the flood sweeps in a frame, each of its 14 sweeps counting. A flood of more than that is spread
     * over some frames (VsGpuLightFlood).
     */
    static final long SWEEPS = 2048;

    /** How long after one flood began the next does at the soonest, however many frames there are. */
    static final long FLOOD_EVERY_NANOS = 1_000_000_000L / 30L;

    /** What there is of each of those now: the autotests set them lower and higher to see what that looks like. */
    public static long sections = SECTIONS, cells = CELLS, texels = TEXELS, sweeps = SWEEPS,
        floodEveryNanos = FLOOD_EVERY_NANOS;

    public static void set(final long sections, final long cells, final long texels) {
        VsShipBudget.sections = sections;
        VsShipBudget.cells = cells;
        VsShipBudget.texels = texels;
    }

    /** The part of the limit from which on ships fade. */
    private static final double FADES = 0.8;

    private record Ask(double distance, long cost) { }

    private final long most;
    private final List<Ask> asks = new ArrayList<>();
    private double full = Double.POSITIVE_INFINITY, none = Double.POSITIVE_INFINITY;

    VsShipBudget(final long most) {
        this.most = most;
    }

    void add(final double distance, final long cost) {
        asks.add(new Ask(distance, cost));
    }

    /** To be called once, after every {@link #add}. */
    void settle() {
        long all = 0L;
        for (final Ask ask : asks) all += ask.cost;
        if (all <= most) return;
        asks.sort(java.util.Comparator.comparingDouble(Ask::distance));
        double last = 0.0;
        long used = 0L;
        for (final Ask ask : asks) {
            used += ask.cost;
            if (used > most * FADES && full == Double.POSITIVE_INFINITY) full = last;
            if (used > most) {
                none = ask.distance;
                break;
            }
            last = ask.distance;
        }
    }

    /** How much of it a ship at this distance gets, 0 to 1. */
    float share(final double distance) {
        if (distance <= full || none == Double.POSITIVE_INFINITY) return 1.0f;
        return distance >= none ? 0.0f : (float) ((none - distance) / (none - full));
    }

    /** From a point to a box. */
    static double distance(final double x, final double y, final double z, final double minX, final double minY,
        final double minZ, final double maxX, final double maxY, final double maxZ) {
        final double dx = Math.max(Math.max(minX - x, x - maxX), 0.0);
        final double dy = Math.max(Math.max(minY - y, y - maxY), 0.0);
        final double dz = Math.max(Math.max(minZ - z, z - maxZ), 0.0);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
