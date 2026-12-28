package org.valkyrienskies.mod.util

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ChunkUnloadsTest {
    @Test fun `reentrant unload can cancel or queue chunks without invalidating the iteration`() {
        val pending = LongOpenHashSet.of(1L, 2L, 3L)
        val visited = mutableListOf<Long>()
        BugFixUtil.processChunkUnloads(pending) { key ->
            visited.add(key)
            pending.clear()
            pending.add(key)
            pending.add(4L)
            true
        }
        assertEquals(1, visited.size)
        assertEquals(setOf(visited.single(), 4L), pending)
    }

    @Test fun `incomplete and failed unloads remain queued for retry`() {
        val pending = LongOpenHashSet.of(1L, 2L)
        BugFixUtil.processChunkUnloads(pending) { it == 1L }
        assertEquals(setOf(2L), pending)
        assertThrows(IllegalStateException::class.java) {
            BugFixUtil.processChunkUnloads(pending) { error("failed unload") }
        }
        assertEquals(setOf(2L), pending)
        BugFixUtil.processChunkUnloads(pending) { true }
        assertEquals(emptySet<Long>(), pending)
    }
}
