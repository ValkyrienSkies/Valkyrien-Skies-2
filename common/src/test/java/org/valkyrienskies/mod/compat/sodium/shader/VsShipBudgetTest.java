package org.valkyrienskies.mod.compat.sodium.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class VsShipBudgetTest {
    private static VsShipBudget of(final long most, final double[] distances) {
        final VsShipBudget budget = new VsShipBudget(most);
        for (final double distance : distances) budget.add(distance, 1L);
        budget.settle();
        return budget;
    }

    @Test
    void everyShipGetsAllOfItWhileThereIsRoom() {
        final double[] distances = {5.0, 1.0, 900.0};
        final VsShipBudget budget = of(3, distances);
        for (final double distance : distances) assertEquals(1.0f, budget.share(distance));
    }

    @Test
    void pastTheLimitTheFarthestFadeOutAndNoMoreThanTheLimitAreLeft() {
        final double[] distances = new double[40];
        for (int i = 0; i < distances.length; i++) distances[i] = i;
        final VsShipBudget budget = of(20, distances);
        int left = 0;
        float last = 1.0f;
        for (final double distance : distances) {
            final float share = budget.share(distance);
            assertTrue(share <= last);
            if (share > 0.0f) left++;
            last = share;
        }
        assertEquals(20, left);
        assertEquals(1.0f, budget.share(10.0));
        assertTrue(budget.share(19.0) < 0.3f);
    }

    /** Ships that change places at the limit do it while there is nothing of either to be seen. */
    @Test
    void aShipThatMovesAwayNeverSteps() {
        final Random random = new Random(7);
        final double[] distances = new double[60];
        for (int i = 0; i < distances.length; i++) distances[i] = random.nextDouble() * 100.0;
        float last = 1.0f;
        for (double at = 0.0; at < 120.0; at += 0.01) {
            distances[0] = at;
            final float share = of(30, distances).share(at);
            assertTrue(Math.abs(share - last) < 0.02f, "from " + last + " to " + share + " at " + at);
            last = share;
        }
        assertEquals(0.0f, last);
    }

    @Test
    void roomIsGivenBackAndNeverTwice() {
        final VsBufferRoom room = new VsBufferRoom();
        final int a = room.allocate(10), b = room.allocate(5), c = room.allocate(7);
        assertEquals(22, room.end());
        room.free(b);
        assertEquals(b, room.allocate(3));
        assertEquals(22, room.allocate(4));
        room.free(a);
        assertEquals(a, room.allocate(10));
        assertEquals(26, room.end());
        room.free(c);
        assertThrows(IllegalStateException.class, () -> room.free(c));
    }
}
