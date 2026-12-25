package org.valkyrienskies.mod.compat.sodium.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class VsShipEmitterListTest {
    /** The brightest of all lamps at a place, one by one. */
    private static int brightest(final float[][] lamps, final double x, final double y, final double z) {
        int best = 0;
        for (final float[] lamp : lamps) {
            final double distance = Math.abs(x - lamp[0]) + Math.abs(y - lamp[1]) + Math.abs(z - lamp[2]);
            best = Math.max(best, (int) Math.floor(lamp[3] - distance));
        }
        return best;
    }

    /** Flywheel asks from many threads, while the render thread puts the next frame's lamps in. */
    @Test
    void findsTheBrightestLampOfManyFromAnyThread() {
        final Random random = new Random(3);
        final float[][] lamps = new float[800][];
        for (int i = 0; i < lamps.length; i++) {
            lamps[i] = new float[] {random.nextFloat() * 160.0f - 80.0f, random.nextFloat() * 100.0f - 50.0f,
                random.nextFloat() * 160.0f - 80.0f, 1 + random.nextInt(15)};
        }
        final VsShipEmitterList list = new VsShipEmitterList();
        try {
            fill(list, lamps);
            final int[] wrong = new int[1];
            final Thread asking = new Thread(() -> wrong[0] = (int) IntStream.range(0, 40_000).parallel().filter(i -> {
                final Random at = new Random(i);
                final double x = at.nextDouble() * 200.0 - 100.0, y = at.nextDouble() * 140.0 - 70.0, z = at.nextDouble() * 200.0 - 100.0;
                return list.maxLightAt(x, y, z) != brightest(lamps, x, y, z);
            }).count());
            asking.start();
            while (asking.isAlive()) fill(list, lamps);
            assertEquals(0, wrong[0]);
        } finally {
            list.delete();
        }
    }

    private static void fill(final VsShipEmitterList list, final float[][] lamps) {
        list.beginFrame();
        for (final float[] lamp : lamps) list.appendEmitter(lamp[0], lamp[1], lamp[2], (int) lamp[3], 0.0f, 0.0f, 0.0f, 1.0f);
        list.settle();
    }
}
