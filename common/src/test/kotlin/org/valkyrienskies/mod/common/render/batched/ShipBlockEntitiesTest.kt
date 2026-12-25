package org.valkyrienskies.mod.common.render.batched

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.chunk.ChunkSource
import net.minecraft.world.level.chunk.LevelChunk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.util.functions.IntBinaryConsumer

class ShipBlockEntitiesTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    @Test
    fun `block entities track edits without a ship mesh`() {
        val chunks = mockk<ChunkSource>()
        val ship = mockk<ClientShip>()
        val chunk = mockk<LevelChunk>()
        val first = mockk<BlockEntity>()
        val entities = mutableMapOf(BlockPos.ZERO to first)
        every { ship.activeChunksSet.forEach(any()) } answers {
            firstArg<IntBinaryConsumer>().accept(0, 0)
        }
        every { chunks.getChunkNow(0, 0) } returns chunk
        every { chunk.blockEntities } returns entities

        val renderer = ShipRenderObject(ship)
        assertEquals(listOf(first), renderer.getBlockEntities(chunks))
        assertEquals(listOf(first), renderer.getBlockEntities(chunks))
        verify(exactly = 1) { chunk.blockEntities }

        entities.clear()
        renderer.invalidateBlockEntities()
        assertTrue(renderer.getBlockEntities(chunks).isEmpty())

        val replacement = mockk<BlockEntity>()
        entities[BlockPos.ZERO] = replacement
        renderer.invalidateBlockEntities()
        assertEquals(listOf(replacement), renderer.getBlockEntities(chunks))
        assertNull(renderer.mesh)
    }
}
