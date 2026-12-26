package org.valkyrienskies.mod.common.assembly

import net.minecraft.world.level.ChunkPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.properties.ChunkClaim
import org.valkyrienskies.mod.common.assembly.AssemblyChunkHolds.Destination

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
    fun hidesOnlyNewClaimsWhileWorldBlocksAreStillHeld() {
        val firstClaim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        val secondClaim = ChunkClaim.getClaimThenToLong(second.x, second.z)
        move(world, first, second)
        holds.releaseReady(12, { if (it == first) Destination.READY else Destination.LOADING }, released::add)
        assertTrue(holds.isReplacement(firstClaim))
        assertTrue(holds.isReplacement(secondClaim))
        holds.releaseReady(13, { Destination.READY }, released::add)
        assertFalse(holds.isReplacement(firstClaim))
        assertFalse(holds.isReplacement(secondClaim))
        move(oldShip, ChunkPos(oldShip.x + 1, oldShip.z))
        assertFalse(holds.isReplacement(ChunkClaim.getClaimThenToLong(oldShip.x, oldShip.z)))
        holds.clear()
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun releasedWorldGeometryCanDelayDrawingButNotBlockUpdates() {
        val claim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        move(world, first)
        var drawn = true
        holds.releaseReady(12, { Destination.READY }, released::add) { drawn && it == world }
        assertTrue(holds.isReplacement(claim))
        assertEquals(0, holds.size)
        assertEquals(listOf(first, world), released)
        drawn = false
        assertFalse(holds.isReplacement(claim))
        holds.releaseReady(13, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
        move(world, first)
        holds.releaseReady(14, { Destination.READY }, released::add) { true }
        holds.releaseReady(50_000_014, { error("already released") }, released::add)
        holds.releaseReady(100_000_014, { error("already released") }, released::add)
        assertFalse(holds.isReplacement(claim))
        assertEquals(listOf(first, world, first, world), released)
    }

    @Test
    fun hidesShipWhileSourceRebuildsAreStillMakingProgress() {
        val drawn = mutableSetOf(world, ChunkPos(5, 7), ChunkPos(6, 7))
        val chunks = drawn.toList() + first
        holds.stop(chunks) { false }
        holds.restart(chunks, 10L, { it == first }, released::add)
        holds.releaseReady(12, { Destination.READY }, released::add, stillDrawn = drawn::contains)
        drawn.remove(world)
        holds.releaseReady(90_000_012L, { error("already released") }, released::add)
        drawn.remove(ChunkPos(5, 7))
        holds.releaseReady(180_000_012L, { error("already released") }, released::add)
        assertTrue(holds.awaitingReplacement)
        holds.releaseReady(270_000_012L, { error("already released") }, released::add)
        assertTrue(holds.awaitingReplacement)
        holds.releaseReady(280_000_012L, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun slowUploadsRetireOneSectionAtATimeWithoutReleasingTheShipEarly() {
        val sources = List(48) { ChunkPos(it, 5) }
        val drawn = sources.toMutableSet()
        val chunks = sources + first
        val claim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        holds.stop(chunks) { false }
        holds.restart(chunks, 0L, { it == first }, released::add)
        holds.releaseReady(1L, { Destination.READY }, released::add, stillDrawn = drawn::contains)
        for ((index, source) in sources.withIndex()) {
            assertTrue(holds.isReplacement(claim))
            drawn.remove(source)
            holds.releaseReady((index + 1) * 25_000_000L, { error("already released") }, released::add)
        }
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun oneSlowRenderFrameDoesNotExposeBothPlatforms() {
        move(world, first)
        val claim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        var drawn = true
        holds.releaseReady(12, { Destination.READY }, released::add, stillDrawn = { drawn })
        holds.releaseReady(175_000_012L, { error("already released") }, released::add)
        assertTrue(holds.isReplacement(claim))
        drawn = false
        assertFalse(holds.isReplacement(claim))
        holds.releaseReady(350_000_012L, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun fluctuatingVisibilityDoesNotExtendTheUploadTimeout() {
        val other = ChunkPos(6, 7)
        val chunks = listOf(world, other, first)
        val drawn = mutableSetOf(world)
        holds.stop(chunks) { false }
        holds.restart(chunks, 0L, { it == first }, released::add)
        holds.releaseReady(1L, { Destination.READY }, released::add, stillDrawn = drawn::contains)
        drawn.add(other)
        holds.releaseReady(50_000_001L, { error("already released") }, released::add)
        drawn.remove(other)
        holds.releaseReady(100_000_001L, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun uploadLimitStartsAfterApplyingSourcePackets() {
        move(world, first)
        var time = 12L
        holds.releaseReady(time, { Destination.READY }, {
            released.add(it)
            time += 150_000_000L
        }, { time }) { true }
        holds.releaseReady(time, { error("already released") }, released::add)
        assertTrue(holds.awaitingReplacement)
        holds.releaseReady(time + 100_000_000L, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun keepsPopulatedShipChunksUntilTheNewShipIsDrawable() {
        move(oldShip, first)
        assertEquals(listOf(first), released)
        assertTrue(oldShip.toLong() in holds)
        assertFalse(first.toLong() in holds)
        holds.releaseReady(11, { Destination.MISSING }, released::add)
        assertEquals(listOf(first), released)
        holds.releaseReady(12, { if (it == first) Destination.READY else Destination.LOADING }, released::add)
        assertEquals(listOf(first, oldShip), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun waitsForEveryDestinationInAMixedBatch() {
        move(world, first, oldShip, second)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(11, { if (it == first) Destination.READY else Destination.LOADING }, released::add)
        assertEquals(2, holds.size)
        holds.releaseReady(12, { Destination.READY }, released::add)
        assertEquals(listOf(first, second, world, oldShip), released)
    }

    @Test
    fun emptyInitialPacketsWaitForBlocks() {
        move(world, first)
        holds.releaseReady(11, { Destination.EMPTY }, released::add)
        assertTrue(world.toLong() in holds)
        holds.releaseReady(12, { Destination.READY }, released::add)
        assertEquals(listOf(first, world), released)
    }

    @Test
    fun splitCanEmptyAnInteriorColumnBeforeTheParentIsDrawn() {
        move(world, first)
        move(first, second)
        val state = { pos: ChunkPos -> if (pos == first) Destination.EMPTY else Destination.READY }
        holds.releaseReady(11, state, released::add)
        assertEquals(listOf(first, second, first), released)
        holds.releaseReady(12, state, released::add)
        assertEquals(listOf(first, second, first, world), released)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun overlappingSplitsKeepTheSourceUntilBothReplacementsAreReady() {
        move(oldShip, first)
        move(oldShip, second)
        holds.releaseReady(12, { if (it == second) Destination.READY else Destination.LOADING }, released::add)
        assertEquals(listOf(first, second), released)
        assertTrue(holds.isReplacement(ChunkClaim.getClaimThenToLong(second.x, second.z)))
        holds.releaseReady(13, { if (it == first) Destination.READY else Destination.LOADING }, released::add)
        assertEquals(listOf(first, second, oldShip), released)
        assertEquals(0, holds.size)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun overlappingWorldMovesShareTheLastSourceUpload() {
        val firstClaim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        val secondClaim = ChunkClaim.getClaimThenToLong(second.x, second.z)
        move(world, first)
        move(world, second)
        holds.releaseReady(12, { if (it == first) Destination.READY else Destination.LOADING }, released::add)
        assertTrue(holds.isReplacement(firstClaim))
        var drawn = true
        holds.releaseReady(13, { Destination.READY }, released::add) { it == world && drawn }
        assertEquals(listOf(first, second, world), released)
        assertTrue(holds.isReplacement(firstClaim))
        assertTrue(holds.isReplacement(secondClaim))
        drawn = false
        assertFalse(holds.isReplacement(firstClaim))
        assertFalse(holds.isReplacement(secondClaim))
        holds.releaseReady(14, { error("already released") }, released::add)
        assertFalse(holds.awaitingReplacement)
    }

    @Test
    fun partiallySharedSourcesKeepEarlierUploads() {
        val claim = ChunkClaim.getClaimThenToLong(first.x, first.z)
        move(world, oldShip, first)
        move(oldShip, second)
        var drawn = true
        holds.releaseReady(12, { if (it == first) Destination.READY else Destination.LOADING }, released::add) {
            it == world && drawn
        }
        assertEquals(listOf(first, second, world), released)
        holds.releaseReady(13, { Destination.READY }, released::add)
        assertEquals(listOf(first, second, world, oldShip), released)
        assertTrue(holds.isReplacement(claim))
        drawn = false
        assertFalse(holds.isReplacement(claim))
    }

    @Test
    fun aNewStopWhileWaitingPreventsPrematureRelease() {
        move(world, first)
        holds.stop(listOf(world, second)) { false }
        holds.releaseReady(14, { Destination.READY }, released::add)
        assertTrue(world.toLong() in holds)
        holds.restart(listOf(world, second), 15, { it != world }, released::add)
        holds.releaseReady(16, { Destination.READY }, released::add)
        assertEquals(listOf(first, second, world), released)
    }

    @Test
    fun missingShipTimesOutAndLevelChangeDropsUnfinishedMoves() {
        move(oldShip, first)
        holds.releaseReady(1_000_000_009L, { Destination.MISSING }, released::add)
        assertEquals(1, holds.size)
        holds.releaseReady(1_000_000_010L, { Destination.MISSING }, released::add)
        assertEquals(listOf(first, oldShip), released)
        move(oldShip, second)
        holds.clear()
        holds.releaseReady(2_000_000_000L, { Destination.READY }, released::add)
        assertEquals(listOf(first, oldShip, second), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun knownShipCanFinishLoadingAfterTheMissingShipTimeout() {
        move(world, first)
        holds.releaseReady(1_500_000_010L, { Destination.LOADING }, released::add)
        assertEquals(listOf(first), released)
        holds.releaseReady(1_600_000_010L, { Destination.READY }, released::add)
        assertEquals(listOf(first, world), released)
        assertEquals(0, holds.size)
    }

    @Test
    fun aFleetBacklogCanKeepProgressingAfterThreeSeconds() {
        move(world, first, second)
        val partial: (ChunkPos) -> Destination = { if (it == first) Destination.READY else Destination.LOADING }
        holds.releaseReady(2_000_000_010L, partial, released::add)
        holds.releaseReady(4_000_000_010L, partial, released::add)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(4_100_000_010L, { Destination.READY }, released::add)
        assertEquals(listOf(first, second, world), released)
    }

    @Test
    fun aPartialLoadStillExpiresWhenColumnsStopArriving() {
        move(world, first, second)
        val partial: (ChunkPos) -> Destination = { if (it == first) Destination.READY else Destination.LOADING }
        holds.releaseReady(2_000_000_010L, partial, released::add)
        holds.releaseReady(3_000_000_010L, { Destination.LOADING }, released::add)
        holds.releaseReady(4_000_000_010L, partial, released::add)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(5_000_000_010L, partial, released::add)
        assertEquals(listOf(first, second, world), released)
    }

    @Test
    fun trackedButStalledShipCannotHoldUpdatesIndefinitely() {
        move(oldShip, first, second)
        holds.releaseReady(2_999_999_999L, {
            if (it == first) Destination.MISSING else Destination.LOADING
        }, released::add)
        assertEquals(listOf(first, second), released)
        holds.releaseReady(3_000_000_010L, { Destination.LOADING }, released::add)
        assertEquals(listOf(first, second, oldShip), released)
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
