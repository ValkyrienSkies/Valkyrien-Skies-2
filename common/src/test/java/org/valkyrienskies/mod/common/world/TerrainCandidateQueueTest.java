package org.valkyrienskies.mod.common.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;

class TerrainCandidateQueueTest {
    @Test
    void drainMovesQueuedPositionsOnce() {
        final TerrainCandidateQueue queue = new TerrainCandidateQueue(8);
        queue.offer(1L);
        queue.offer(2L);
        queue.offer(1L);
        final LongOpenHashSet target = new LongOpenHashSet(new long[] {3L});
        assertFalse(queue.drainTo(target));
        assertEquals(new LongOpenHashSet(new long[] {1L, 2L, 3L}), target);

        final LongOpenHashSet second = new LongOpenHashSet();
        assertFalse(queue.drainTo(second));
        assertTrue(second.isEmpty());
    }

    @Test
    void repeatedEventsDoNotRenewAge() {
        final TerrainCandidateQueue queue = new TerrainCandidateQueue(8);
        final LongLinkedOpenHashSet backlog = new LongLinkedOpenHashSet();
        queue.offer(90);
        queue.offer(2);
        queue.drainTo(backlog);
        queue.offer(8);
        queue.offer(90);
        queue.offer(7);
        queue.drainTo(backlog);
        assertArrayEquals(new long[] {90, 2, 8, 7}, backlog.toLongArray());
    }

    @Test
    void overflowRequestsRescanAndRecovers() {
        final TerrainCandidateQueue queue = new TerrainCandidateQueue(2);
        queue.offer(1L);
        queue.offer(2L);
        queue.offer(2L);
        queue.offer(3L);
        queue.offer(4L);
        final LongOpenHashSet target = new LongOpenHashSet();
        assertTrue(queue.drainTo(target));
        assertTrue(target.isEmpty());

        queue.offer(5L);
        assertFalse(queue.drainTo(target));
        assertEquals(new LongOpenHashSet(new long[] {5L}), target);
    }
}
