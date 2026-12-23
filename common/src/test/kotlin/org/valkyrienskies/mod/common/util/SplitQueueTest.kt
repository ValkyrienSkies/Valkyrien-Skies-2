package org.valkyrienskies.mod.common.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SplitQueueTest {
    private val queue = SplitQueue()

    @Test
    fun shipsQueuedTogetherAreAllProcessedOnce() {
        queue.queue("overworld", 1, 2)
        queue.queue("overworld", 2, 2)
        assertTrue(queue.tick("overworld").isEmpty())
        assertTrue(queue.tick("overworld").isEmpty())
        assertEquals(listOf(1L, 2L), queue.tick("overworld").sorted())
        assertTrue(queue.tick("overworld").isEmpty())
    }

    @Test
    fun blockUpdatesResetOnlyTheirShipsGraceTimer() {
        queue.queue("overworld", 1, 1)
        queue.queue("overworld", 2, 1)
        queue.tick("overworld")
        queue.queue("overworld", 1, 1)
        assertEquals(listOf(2L), queue.tick("overworld"))
        assertEquals(listOf(1L), queue.tick("overworld"))
        assertTrue(queue.tick("overworld").isEmpty())
    }

    @Test
    fun retriesAndNewPiecesSurviveProcessingTheReadyShips() {
        queue.queue("overworld", 1, 0)
        queue.queue("overworld", 2, 0)
        for (id in queue.tick("overworld")) {
            queue.queue("overworld", id, 1)
            queue.queue("overworld", id + 2, 0)
        }
        assertEquals(listOf(3L, 4L), queue.tick("overworld").sorted())
        assertEquals(listOf(1L, 2L), queue.tick("overworld").sorted())
    }

    @Test
    fun dimensionsCountDownSeparately() {
        queue.queue("overworld", 1, 0)
        queue.queue("nether", 1, 1)
        assertEquals(listOf(1L), queue.tick("overworld"))
        assertTrue(queue.tick("nether").isEmpty())
        assertEquals(listOf(1L), queue.tick("nether"))
    }
}
