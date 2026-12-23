package org.valkyrienskies.mod.common.assembly

import net.minecraft.world.level.ChunkPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AssemblyChunkHoldsTest {
    private val holds = AssemblyChunkHolds()
    private val released = mutableListOf<ChunkPos>()
    private val world = ChunkPos(4, 7)
    private val oldShip = ChunkPos(-1_790_000, 768_000)
    private val first = ChunkPos(-1_789_744, 768_000)
    private val second = ChunkPos(-1_789_488, 768_000)

    private fun move(vararg chunks: ChunkPos) {
        holds.stop(chunks.toList()) { it == oldShip.toLong() }
        holds.restart(chunks.toList(), 10L, { it != world }, released::add)
    }

    @Test
    fun keepsPopulatedShipChunksUntilTheNewShipIsDrawable() {
        move(oldShip, first)
        assertEquals(listOf(first), released)
        assertTrue(oldShip.toLong() in holds)
        assertFalse(first.toLong() in holds)
        holds.releaseReady(11, { false }, released::add)
        assertEquals(listOf(first), released)
        holds.releaseReady(12, { it == first }, released::add)
        assertEquals(listOf(first, oldShip), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun waitsForEveryDestinationInAMixedBatch() {
        move(world, first, oldShip, second)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(11, { it == first }, released::add)
        assertEquals(2, holds.size)
        holds.releaseReady(12, { true }, released::add)
        assertEquals(listOf(first, second, world, oldShip), released)
    }

    @Test
    fun overlappingSplitsKeepTheSourceUntilBothReplacementsAreReady() {
        move(oldShip, first)
        move(oldShip, second)
        holds.releaseReady(12, { it == second }, released::add)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(13, { it == first }, released::add)
        assertEquals(listOf(first, second, oldShip), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun aNewStopWhileWaitingPreventsPrematureRelease() {
        move(world, first)
        holds.stop(listOf(world, second)) { false }
        holds.releaseReady(14, { true }, released::add)
        assertTrue(world.toLong() in holds)
        holds.restart(listOf(world, second), 15, { it != world }, released::add)
        holds.releaseReady(16, { true }, released::add)
        assertEquals(listOf(first, second, world), released)
    }

    @Test
    fun missingShipTimesOutAndLevelChangeDropsUnfinishedMoves() {
        move(oldShip, first)
        holds.releaseReady(1_000_000_009L, { false }, released::add)
        assertEquals(1, holds.size)
        holds.releaseReady(1_000_000_010L, { false }, released::add)
        assertEquals(listOf(first, oldShip), released)
        move(oldShip, second)
        holds.clear()
        holds.releaseReady(2_000_000_000L, { true }, released::add)
        assertEquals(listOf(first, oldShip, second), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun singleSidedAndAlreadyPopulatedTransfersReleaseImmediately() {
        move(world)
        move(oldShip)
        move(first, second)
        assertEquals(listOf(world, oldShip, first, second), released)
        assertEquals(0, holds.size)
    }
}
