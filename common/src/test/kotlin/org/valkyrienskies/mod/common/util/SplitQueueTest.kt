package org.valkyrienskies.mod.common.util

import org.joml.primitives.AABBi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ServerShip
import java.util.function.Consumer

class SplitQueueTest {
    private val queue = SplitQueue()

    @Test
    fun shipsQueuedTogetherAreAllProcessedOnce() {
        queue.queue("overworld", 1, 2)
        queue.queue("overworld", 2, 2)
        assertTrue(queue.tick("overworld").isEmpty())
        assertTrue(queue.tick("overworld").isEmpty())
        assertEquals(setOf(1L, 2L), queue.tick("overworld").keys)
        assertTrue(queue.tick("overworld").isEmpty())
    }

    @Test
    fun blockUpdatesResetOnlyTheirShipsGraceTimer() {
        queue.queue("overworld", 1, 1)
        queue.queue("overworld", 2, 1)
        queue.tick("overworld")
        queue.queue("overworld", 1, 1)
        assertEquals(setOf(2L), queue.tick("overworld").keys)
        assertEquals(setOf(1L), queue.tick("overworld").keys)
        assertTrue(queue.tick("overworld").isEmpty())
    }

    @Test
    fun retriesAndNewPiecesSurviveProcessingTheReadyShips() {
        queue.queue("overworld", 1, 0)
        queue.queue("overworld", 2, 0)
        for (id in queue.tick("overworld").keys) {
            queue.queue("overworld", id, 1)
            queue.queue("overworld", id + 2, 0)
        }
        assertEquals(setOf(3L, 4L), queue.tick("overworld").keys)
        assertEquals(setOf(1L, 2L), queue.tick("overworld").keys)
    }

    @Test
    fun editsDoNotDelayOrDiscardADeferredExplosion() {
        val impulse = Consumer<ServerShip> {}
        queue.queue("overworld", 1, 0, after = impulse)
        queue.queue("overworld", 1, 5)
        queue.queue("overworld", 1, 0, after = Consumer { error("duplicate impulse") })
        assertEquals(impulse, queue.tick("overworld").getValue(1).after)
        assertTrue(queue.tick("overworld").isEmpty())
    }

    @Test
    fun dimensionsCountDownSeparately() {
        queue.queue("overworld", 1, 0)
        queue.queue("nether", 1, 1)
        assertEquals(setOf(1L), queue.tick("overworld").keys)
        assertTrue(queue.tick("nether").isEmpty())
        assertEquals(setOf(1L), queue.tick("nether").keys)
    }

    @Test
    fun laterEditsInvalidateOnlyTheirOwnAssemblyBounds() {
        val bounds = AABBi(-2, 128, 15, 3, 129, 16)
        queue.queue("overworld", 1, 0, bounds)
        queue.queue("overworld", 2, 0, bounds)
        bounds.maxX = 9
        queue.queue("overworld", 1, 0)
        val ready = queue.tick("overworld")
        assertNull(ready.getValue(1).assemblyBounds)
        assertEquals(AABBi(-2, 128, 15, 3, 129, 16), ready.getValue(2).assemblyBounds)
    }
}
