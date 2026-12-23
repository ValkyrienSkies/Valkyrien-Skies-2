import java.lang.management.ManagementFactory;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.core.impl.bodies.properties.BodyTransformImpl;

/**
 * Microbenchmark for vs-core's double-transform guard. Run the same class against two cores' impl classes (main and
 * double-transform-guard) and compare; see autotest/perf/guard_bench.sh.
 *
 *   transform   ShipTransform.getShipToWorld().transformPosition on shipyard points: the guard's check, no detection
 *   detect      the same on WORLD points: every call is a double transform (the guard's warn path)
 *   create      a new BodyTransformImpl per op, both matrices read and one point transformed, as a ship's per-tick
 *               transform is; also bytes allocated per op
 */
public final class GuardBench {
    static double sink;

    static BodyTransformImpl transform(final double yaw) {
        return new BodyTransformImpl(new Vector3d(100.5, 64.25, 200.5), new Quaterniond().rotateY(yaw),
            new Vector3d(1, 1, 1), new Vector3d(-28665848.5, 64.5, 12290048.5));
    }

    static double transformLoop(final Matrix4dc m, final double baseX, final double baseZ, final int n) {
        final Vector3d dest = new Vector3d();
        double acc = 0;
        for (int i = 0; i < n; i++) {
            m.transformPosition(baseX + (i & 63), 64 + (i & 7), baseZ + ((i >> 6) & 63), dest);
            acc += dest.x;
        }
        return acc;
    }

    static double createLoop(final int n) {
        final Vector3d dest = new Vector3d();
        double acc = 0;
        for (int i = 0; i < n; i++) {
            final ShipTransform t = transform(i * 1e-4);
            final Matrix4dc s = t.getShipToWorld();
            final Matrix4dc w = t.getWorldToShip();
            s.transformPosition(-28665848.5, 64.5, 12290048.5, dest);
            acc += dest.x + w.m30();
        }
        return acc;
    }

    static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean())
            .getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    public static void main(final String[] args) {
        final ShipTransform t = transform(0.3);
        final Matrix4dc shipToWorld = t.getShipToWorld();
        System.out.println("core: shipToWorld is " + shipToWorld.getClass().getSimpleName());
        final double yardX = -28665848.5, yardZ = 12290048.5, worldX = 100.5, worldZ = 200.5;

        final int transformN = 20_000_000, detectN = 200_000, createN = 2_000_000;
        // Warm up every path first, so each is compiled before it is timed.
        for (int w = 0; w < 5; w++) {
            sink += transformLoop(shipToWorld, yardX, yardZ, transformN / 5);
            sink += transformLoop(shipToWorld, worldX, worldZ, detectN / 5);
            sink += createLoop(createN / 5);
        }
        for (int rep = 0; rep < 5; rep++) {
            long t0 = System.nanoTime();
            sink += transformLoop(shipToWorld, yardX, yardZ, transformN);
            final double transformNs = (System.nanoTime() - t0) / (double) transformN;

            t0 = System.nanoTime();
            sink += transformLoop(shipToWorld, worldX, worldZ, detectN);
            final double detectNs = (System.nanoTime() - t0) / (double) detectN;

            final long a0 = allocated();
            t0 = System.nanoTime();
            sink += createLoop(createN);
            final double createNs = (System.nanoTime() - t0) / (double) createN;
            final double createBytes = (allocated() - a0) / (double) createN;

            System.out.printf("rep %d: transform %.2f ns, detect %.1f ns, create %.1f ns %.0f B%n",
                rep, transformNs, detectNs, createNs, createBytes);
        }
        System.out.println("sink " + (sink != 0));
    }
}
