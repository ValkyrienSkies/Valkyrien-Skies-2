package org.valkyrienskies.mod.common.render.batched

import io.mockk.every
import io.mockk.mockk
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ClientShip

class ShipRemeshTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun shipViewReusesChunksWithinOneBuildAndSeesLiveEdits() {
        val level = mockk<ClientLevel>()
        val ship = mockk<ClientShip>()
        val pos = BlockPos(-17, 48, -33)
        val neighbor = pos.east()
        val alias = pos.offset(64, 0, 0)
        var state = Blocks.STONE.defaultBlockState()
        var reads = 0
        fun column(position: BlockPos): LevelChunk {
            val chunk = mockk<LevelChunk>()
            every { chunk.pos } returns ChunkPos(position)
            every { chunk.getBlockState(position) } answers { state }
            every { chunk.getFluidState(position) } answers { state.fluidState }
            return chunk
        }
        val columns = listOf(pos, neighbor, alias).associate { ChunkPos(it) to column(it) }.toMutableMap()
        every { level.getChunk(any<Int>(), any<Int>()) } answers {
            reads++
            columns.getValue(ChunkPos(firstArg<Int>(), secondArg<Int>()))
        }
        every { level.isOutsideBuildHeight(any<Int>()) } answers { firstArg<Int>() >= 320 }
        val rock = Blocks.GRANITE.defaultBlockState()
        every { columns.getValue(ChunkPos(alias)).getBlockState(alias) } returns rock
        val view = ShipShadeRemovingGetter().forShip(level, ship, null)
        repeat(16) {
            assertEquals(state, view.getBlockState(pos))
            assertEquals(state, view.getBlockState(neighbor))
        }
        state = Blocks.WATER.defaultBlockState()
        assertEquals(state, view.getBlockState(pos))
        assertEquals(state.fluidState, view.getFluidState(pos))
        assertEquals(2, reads)
        assertEquals(rock, view.getBlockState(alias))
        assertEquals(state, view.getBlockState(pos))
        assertEquals(4, reads)

        val replacement = column(pos)
        val glass = Blocks.GLASS.defaultBlockState()
        every { replacement.getBlockState(pos) } returns glass
        columns[ChunkPos(pos)] = replacement
        view.forShip(level, ship, null)
        assertEquals(glass, view.getBlockState(pos))
        assertEquals(5, reads)

        val above = pos.above(300)
        every { level.getBlockState(above) } returns Blocks.VOID_AIR.defaultBlockState()
        assertEquals(Blocks.VOID_AIR.defaultBlockState(), view.getBlockState(above))
        every { level.getBlockState(pos) } returns state
        assertEquals(state, view.forLevel(level).getBlockState(pos))
        assertEquals(5, reads)
    }

    @Test
    fun emptyAndInactiveSectionsDoNotUseTheMeshBudget() {
        val level = mockk<ClientLevel>()
        val ship = mockk<ClientShip>()
        val chunk = mockk<LevelChunk>()
        val full = mockk<LevelChunkSection>()
        val air = mockk<LevelChunkSection>()
        every { ship.activeChunksSet.contains(any(), any()) } answers { firstArg<Int>() >= 0 }
        every { level.getChunk(any<Int>(), any<Int>()) } returns chunk
        every { level.minSection } returns -4
        every { level.maxSection } returns 20
        every { level.sectionsCount } returns 24
        every { level.getSectionIndexFromSectionY(any()) } answers { firstArg<Int>() + 4 }
        every { chunk.sections } returns Array(24) { if (it == 12) full else air }
        every { full.hasOnlyAir() } returns false
        every { air.hasOnlyAir() } returns true
        val renderer = ShipRenderObject(ship)
        for (x in -2 until 12) {
            for (y in -5..20) renderer.markSectionLightDirty(x, y, 0)
        }
        val batch = renderer.takeDirtySections(level, true)
        assertEquals((0 until 12).map { SectionPos.asLong(it, 8, 0) }.toSet(), batch.toSet())
        assertTrue(renderer.takeDirtySections(level, true).isEmpty())

        repeat(37) { renderer.markSectionDirty(it, 8, 0) }
        assertEquals(32, renderer.takeDirtySections(level, true).size)
        assertEquals(5, renderer.takeDirtySections(level, true).size)
    }
}
