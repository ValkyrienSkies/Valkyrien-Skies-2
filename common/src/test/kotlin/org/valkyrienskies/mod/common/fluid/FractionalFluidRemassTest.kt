package org.valkyrienskies.mod.common.fluid

import io.mockk.*
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import org.joml.Vector3i
import org.joml.Vector3ic
import org.joml.primitives.AABBi
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.util.functions.IntBinaryConsumer
import org.valkyrienskies.core.internal.world.RootVoxelMassBackfill
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.core.internal.world.chunks.VsiBlockType
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import java.math.BigDecimal

class FractionalFluidRemassTest {
    companion object {
        @JvmStatic @BeforeAll fun bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
    }

    @Test fun `legacy mass backfill requires only the active chunks inside the hull`() {
        val ship = mockk<LoadedServerShip>(relaxed = true)
        every { ship.shipAABB } returns null
        every { ship.activeChunksSet.size } returns 2
        every { ship.activeChunksSet.forEach(any()) } answers {
            firstArg<IntBinaryConsumer>().apply { accept(-1, 2); accept(0, 2) }
            Unit
        }
        val loading = mockk<LevelChunk>()
        every { loading.pos } returns ChunkPos(-1, 2)
        assertNull(BlockStateInfo.rootVoxelBlocks(ship, loading) { _, _ -> null })
        val adjacent = mockk<LevelChunk>()
        every { adjacent.sections } returns emptyArray()
        val section = mockk<LevelChunkSection>()
        every { loading.sections } returns arrayOf(section)
        every { loading.getSectionYFromSectionIndex(0) } returns -1
        every { section.hasOnlyAir() } returns false
        every { section.getBlockState(any(),any(),any()) } returns Blocks.AIR.defaultBlockState()
        every { section.getBlockState(3,2,1) } returns Blocks.STONE.defaultBlockState()
        val cells = BlockStateInfo.rootVoxelBlocks(ship, loading) { x, z ->
            assertEquals(0, x)
            assertEquals(2, z)
            adjacent
        }
        assertEquals(mapOf(Vector3i(-13, -14, 33) to Blocks.STONE.defaultBlockState()), cells)

        every { ship.shipAABB } returns AABBi(-16, -16, 32, 0, 0, 48)
        val bounded = BlockStateInfo.rootVoxelBlocks(ship, loading) { _, _ ->
            error("The neighbor outside the hull may never be loaded")
        }
        assertEquals(cells, bounded)

        val loaded = mutableListOf<ChunkPos>()
        val fetch = { x: Int, z: Int -> loaded.add(ChunkPos(x, z)); adjacent }
        every { ship.shipAABB } returns null
        assertNull(BlockStateInfo.rootVoxelBlocks(ship, loading, fetch) { _, _ -> null })
        every { ship.shipAABB } returns AABBi(-16, -16, 32, 1, 0, 48)
        every { ship.chunkClaim.contains(0, 2) } returns false
        assertNull(BlockStateInfo.rootVoxelBlocks(ship, loading, fetch) { _, _ -> null })
        every { ship.chunkClaim.contains(0, 2) } returns true
        assertNull(BlockStateInfo.rootVoxelBlocks(ship, loading) { _, _ -> null })
        assertTrue(loaded.isEmpty())
        val recovered = BlockStateInfo.rootVoxelBlocks(ship, loading, fetch) { _, _ -> null }
        assertEquals(listOf(ChunkPos(0, 2)), loaded)
        assertEquals(cells, recovered)
    }

    @Test fun `a hull with mixed legacy weights uses the saved total to choose the release`() {
        val registry = BlockStateInfo.javaClass.getDeclaredField("SORTED_REGISTRY").apply { isAccessible = true }
        val previous = registry.get(null)
        try {
            registry.set(null, emptyList<Any>())
            mockkObject(BlockStateInfo)
            val level = mockk<ServerLevel>()
            val server = mockk<MinecraftServer>(moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
            val world = mockk<VsiServerShipWorld>(moreInterfaces = arrayOf(RootVoxelMassBackfill::class))
            val backfill = world as RootVoxelMassBackfill
            val ship = mockk<LoadedServerShip>(relaxed = true)
            val loading = mockk<LevelChunk>()
            val iron = Blocks.IRON_BLOCK.defaultBlockState()
            val button = Blocks.STONE_BUTTON.defaultBlockState()
            val blocks = mutableMapOf<Vector3ic, BlockState>(Vector3i() to iron, Vector3i(16, 0, 0) to button)
            val cells = mapOf<Vector3ic, Double>(Vector3i() to 7850.0, Vector3i(16, 0, 0) to 30.0)
            every { BlockStateInfo.get(iron) } returns (7850.0 to mockk())
            every { BlockStateInfo.get(button) } returns (30.0 to mockk())
            every { level.server } returns server
            every { (server as IShipObjectWorldServerProvider).shipObjectWorld } returns world
            every { ship.id } returns 11L
            every { backfill.needsRootVoxelMassBackfill(11L) } returns true
            every { BlockStateInfo.rootVoxelBlocks(ship, loading, null, any()) } returns blocks
            val attempts = mutableListOf<Map<Vector3ic, Double>>()
            every { backfill.supplyRootVoxelMasses(11L, capture(attempts)) } answers {
                lastArg<Map<Vector3ic, Double>>().values.sum() == ship.inertiaData.mass
            }

            every { ship.inertiaData.mass } returns 785.5
            BlockStateInfo.backfillShipMasses(level, ship, loading)
            val oldWeights = mapOf<Vector3ic, Double>(Vector3i() to 785.0, Vector3i(16, 0, 0) to 0.5)
            assertEquals(listOf(cells, oldWeights), attempts)

            attempts.clear()
            every { BlockStateInfo.rootVoxelBlocks(ship, null, any(), any()) } returns mutableMapOf(Vector3i() to iron)
            BlockStateInfo.recoverShipMasses(level, ship, backfill, null, Vector3i(16, 0, 0) to button)
            assertEquals(listOf(cells, oldWeights), attempts)

            for (mass in listOf(7880.0, 2500.0)) {
                attempts.clear()
                every { ship.inertiaData.mass } returns mass
                BlockStateInfo.backfillShipMasses(level, ship, loading)
                assertEquals(listOf(cells), attempts)
            }
        } finally {
            unmockkAll()
            registry.set(null, previous)
        }
    }

    @Test fun `mass recalculation rebuilds the saved source quantity without debiting its carrier`() {
        val registry = BlockStateInfo.javaClass.getDeclaredField("SORTED_REGISTRY").apply { isAccessible = true }
        val previousRegistry = registry.get(null)
        try {
            registry.set(null, emptyList<Any>())
            mockkObject(BlockStateInfo)
            mockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
            val level = mockk<ServerLevel>()
            val world = mockk<VsiServerShipWorld>(relaxed = true)
            val ship = mockk<LoadedServerShip>(relaxed = true)
            val server = mockk<MinecraftServer>(moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
            val air = mockk<VsiBlockType>()
            val water = mockk<VsiBlockType>()
            val sources = FractionalFluidSources().apply {
                setAmount("water", 0, 0, 0, "minecraft:water", BigDecimal("127.25"))
            }
            every { (server as IShipObjectWorldServerProvider).fractionalFluidSources } returns sources
            every { level.server } returns server
            every { level.dimensionId } returns "water"
            every { level.shipObjectWorld } returns world
            every { level.getBlockState(BlockPos.ZERO) } returns Blocks.WATER.defaultBlockState()
            every { ship.shipAABB } returns AABBi(0, 0, 0, 0, 0, 0)
            every { ship.isStatic } returns false
            every { ship.inertiaData.mass } returns 100.0
            every { BlockStateInfo.get(Blocks.AIR.defaultBlockState()) } returns (0.0 to air)
            every { BlockStateInfo.get(Blocks.WATER.defaultBlockState()) } returns (2.0 to water)
            assertTrue(BlockStateInfo.remassShip(level, ship))
            verify(exactly = 1) { world.onSetBlock(0, 0, 0, "water", air, water, 0.0, 2.0, 127) }
            verify(exactly = 0) { world.onSetBlock(0, 0, 0, "water", air, water, 0.0, 2.0) }
            assertEquals(BigDecimal("127.25"), sources.amount("water", 0, 0, 0, "minecraft:water"))
            verify { ship.isStatic = false }
        } finally {
            unmockkAll()
            registry.set(null, previousRegistry)
        }
    }
}
