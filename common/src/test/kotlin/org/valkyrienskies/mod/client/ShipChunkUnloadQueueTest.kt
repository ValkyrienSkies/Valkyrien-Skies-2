package org.valkyrienskies.mod.client

import net.minecraft.world.level.ChunkPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.properties.ChunkClaim

class ShipChunkUnloadQueueTest {
    private val queue = ShipChunkUnloadQueue()
    private val x = -1782497
    private val z = 5007
    private val claim = ChunkClaim.getClaimThenToLong(x, z)

    @Test
    fun `a departing claim drops its data and adjacent placeholders only once`() {
        queue.track(x, z)
        queue.track(x - 1, z)
        queue.track(x, z)
        queue.track(z, x)
        queue.unload(claim)
        queue.unload(claim)
        val removed = setOf(ChunkPos(queue.removeFirst()), ChunkPos(queue.removeFirst()))
        assertEquals(setOf(ChunkPos(x, z), ChunkPos(x - 1, z)), removed)
        assertTrue(queue.isEmpty)
        queue.unload(ChunkClaim.getClaimThenToLong(z, x))
        assertEquals(ChunkPos(z, x), ChunkPos(queue.removeFirst()))
    }

    @Test
    fun `a packet received before the queue drains cancels just its own unload`() {
        queue.track(x, z)
        queue.track(x - 1, z)
        queue.unload(claim)
        queue.track(x, z)
        assertEquals(ChunkPos(x - 1, z), ChunkPos(queue.removeFirst()))
        assertTrue(queue.isEmpty)
        queue.unload(claim)
        assertEquals(ChunkPos(x, z), ChunkPos(queue.removeFirst()))
        assertTrue(queue.isEmpty)
    }
}
