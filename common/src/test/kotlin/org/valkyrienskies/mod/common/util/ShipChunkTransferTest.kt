package org.valkyrienskies.mod.common.util

import com.mojang.serialization.Lifecycle
import io.mockk.every
import io.mockk.mockk
import it.unimi.dsi.fastutil.shorts.ShortArrayList
import it.unimi.dsi.fastutil.shorts.ShortList
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.MappedRegistry
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.ShortTag
import net.minecraft.nbt.Tag
import net.minecraft.server.Bootstrap
import net.minecraft.server.level.ServerChunkCache
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ThreadedLevelLightEngine
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelHeightAccessor
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.ChunkSource
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.ticks.LevelChunkTicks
import net.minecraft.world.ticks.SavedTick
import net.minecraft.world.ticks.ScheduledTick
import net.minecraft.world.ticks.TickPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class ShipChunkTransferTest {
    companion object {
        @BeforeAll @JvmStatic fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val tall = LevelHeightAccessor.create(-64, 1024)
    private val lower = LevelHeightAccessor.create(0, 320)
    private val offsets = arrayOfNulls<ShortList>(tall.sectionsCount)
    private val entities = mutableSetOf<BlockPos>()
    private val blocks = LevelChunkTicks<Block>()
    private val fluids = LevelChunkTicks<Fluid>()
    private val empty = mockk<LevelChunkSection> { every { hasOnlyAir() } returns true }
    private val full = mockk<LevelChunkSection> { every { hasOnlyAir() } returns false }
    private val sections = Array(tall.sectionsCount) { empty }
    private val chunk = mockk<LevelChunk> {
        every { minBuildHeight } returns tall.minBuildHeight
        every { maxBuildHeight } returns tall.maxBuildHeight
        every { sectionsCount } returns tall.sectionsCount
        every { getSectionYFromSectionIndex(any()) } answers { tall.getSectionYFromSectionIndex(firstArg()) }
        every { getSection(any()) } answers { this@ShipChunkTransferTest.sections[firstArg<Int>()] }
        every { postProcessing } returns offsets
        every { blockEntitiesPos } returns entities
        every { ticksForSerialization } returns ChunkAccess.TicksToSave(blocks, fluids)
    }

    @Test fun `shipyard uses one section offset for the full height of the ship`() {
        for (y in listOf(0, 319)) sections[tall.getSectionIndex(y)] = full
        assertEquals(0, ShipChunkTransfer.offsetY(listOf(chunk), lower))
        for (y in listOf(-1, 320, 500)) {
            sections[tall.getSectionIndex(y)] = full
            assertThrows(IllegalArgumentException::class.java) { ShipChunkTransfer.offsetY(listOf(chunk), lower) }
            sections[tall.getSectionIndex(y)] = empty
        }
        sections.fill(empty)
        sections[tall.getSectionIndex(500)] = full
        val offset = ShipChunkTransfer.offsetY(listOf(chunk), lower)
        assertEquals(0, offset and 15)
        assertEquals(148, 500 + offset)
        val other = mockk<LevelChunk> {
            every { sectionsCount } returns 0
            every { blockEntitiesPos } returns setOf(BlockPos(16, 64, 0))
            every { ticksForSerialization } returns ChunkAccess.TicksToSave(blocks, fluids)
        }
        assertThrows(IllegalArgumentException::class.java) { ShipChunkTransfer.offsetY(listOf(chunk, other), lower) }
    }

    @Test fun `pending inventory and post processing data cannot be clipped`() {
        entities.add(BlockPos(0, -1, 0))
        assertEquals(160, ShipChunkTransfer.offsetY(listOf(chunk), lower))
        offsets[tall.getSectionIndex(320)] = ShortArrayList.of(1.toShort())
        assertThrows(IllegalArgumentException::class.java) { ShipChunkTransfer.offsetY(listOf(chunk), lower) }
    }

    @Test fun `queued and still packed ticks are checked before copying`() {
        blocks.schedule(ScheduledTick(Blocks.STONE, BlockPos(0, 0, 0), 12L, 1L))
        assertEquals(0, ShipChunkTransfer.offsetY(listOf(chunk), lower))
        fluids.schedule(ScheduledTick(Fluids.WATER, BlockPos(0, 320, 0), 14L, 1L))
        assertThrows(IllegalArgumentException::class.java) { ShipChunkTransfer.offsetY(listOf(chunk), lower) }
        val packed = LevelChunkTicks(listOf(SavedTick(Blocks.STONE, BlockPos(0, -1, 0), 4, TickPriority.NORMAL)))
        every { chunk.ticksForSerialization } returns ChunkAccess.TicksToSave(packed, fluids)
        assertThrows(IllegalArgumentException::class.java) { ShipChunkTransfer.offsetY(listOf(chunk), lower) }
    }

    @Test fun `vanilla serialization preserves chests and tick delays across a floor change`() {
        val biomes = MappedRegistry(Registries.BIOME, Lifecycle.stable())
        biomes.register(Biomes.PLAINS, mockk(), Lifecycle.stable())
        val structures = MappedRegistry(Registries.STRUCTURE, Lifecycle.stable())
        val registries = RegistryAccess.ImmutableRegistryAccess(listOf(biomes.freeze(), structures.freeze()))
        fun level(height: LevelHeightAccessor, time: Long): ServerLevel {
            val level = mockk<ServerLevel>(relaxed = true)
            val chunks = mockk<ServerChunkCache>(relaxed = true)
            val lighting = mockk<ThreadedLevelLightEngine>(relaxed = true)
            every { (level as Level).chunkSource } returns chunks
            every { (chunks as ChunkSource).lightEngine } returns lighting
            ServerLevel::class.java.getDeclaredField("chunkSource").apply { isAccessible = true }.set(level, chunks)
            ServerChunkCache::class.java.getDeclaredField("lightEngine").apply { isAccessible = true }.set(chunks, lighting)
            every { lighting.minLightSection } returns height.minSection - 1
            every { lighting.maxLightSection } returns height.maxSection + 1
            every { lighting.getLayerListener(any()).getDataLayerData(any()) } returns null
            every { level.poiManager } returns mockk(relaxed = true)
            every { level.registryAccess() } returns registries
            every { level.level } returns level
            every { level.levelData.gameTime } returns time
            every { level.gameTime } returns time
            every { level.minBuildHeight } returns height.minBuildHeight
            every { level.maxBuildHeight } returns height.maxBuildHeight
            every { level.height } returns height.height
            every { level.minSection } returns height.minSection
            every { level.maxSection } returns height.maxSection
            every { level.sectionsCount } returns height.sectionsCount
            every { level.getSectionIndexFromSectionY(any()) } answers { height.getSectionIndexFromSectionY(firstArg()) }
            return level
        }
        for (y in listOf(64, 500)) {
            val source = LevelChunk(level(tall, 100L), ChunkPos(0, 0))
            val destination = level(lower, 800L)
            val pos = BlockPos(4, y, 7)
            val state = Blocks.CHEST.defaultBlockState()
            for ((index, location) in listOf(pos, pos.east()).withIndex()) {
                source.getSection(tall.getSectionIndex(location.y)).setBlockState(location.x, y and 15, location.z, state)
                val chest = ChestBlockEntity(location, state)
                chest.setItem(0, ItemStack(Items.DIAMOND, index + 2))
                if (index == 0) source.setBlockEntity(chest) else source.setBlockEntityNbt(chest.saveWithFullMetadata())
            }
            source.blockTicks.schedule(ScheduledTick(Blocks.CHEST, pos, 115L, 1L))
            source.fluidTicks.schedule(ScheduledTick(Fluids.WATER, pos.above(), 120L, 2L))
            val offset = ShipChunkTransfer.offsetY(listOf(source), destination)
            val dest = pos.offset(0, offset, 0)
            assertEquals(if (y == 64) pos else BlockPos(4, 148, 7), dest)
            val copy = ShipChunkTransfer.copyAsProtoChunk(source, destination, offset)
            for ((index, location) in listOf(dest, dest.east()).withIndex()) {
                assertEquals(state, copy.getBlockState(location))
                val restored = ChestBlockEntity(location, state)
                restored.load(checkNotNull(copy.getBlockEntityNbt(location)))
                assertEquals(Items.DIAMOND, restored.getItem(0).item)
                assertEquals(index + 2, restored.getItem(0).count)
            }
            val nextBlock = copy.unpackBlockTicks().apply { unpack(destination.gameTime) }.peek()!!
            val nextFluid = copy.unpackFluidTicks().apply { unpack(destination.gameTime) }.peek()!!
            assertEquals(dest, nextBlock.pos())
            assertEquals(815L, nextBlock.triggerTick())
            assertEquals(dest.above(), nextFluid.pos())
            assertEquals(820L, nextFluid.triggerTick())
        }
    }

    @Test fun `post processing keeps its absolute section when the floor changes`() {
        val chunkTag = CompoundTag()
        val entries = ListTag()
        repeat(tall.sectionsCount) { entries.add(ListTag()) }
        entries.getList(tall.getSectionIndex(16)).add(ShortTag.valueOf(42))
        chunkTag.put("PostProcessing", entries)
        for ((source, destination) in listOf(tall to lower, lower to tall)) {
            ShipChunkTransfer.alignPostProcessing(chunkTag, source, destination, 0)
            val aligned = chunkTag.getList("PostProcessing", Tag.TAG_LIST.toInt())
            assertEquals(destination.sectionsCount, aligned.size)
            assertEquals(42.toShort(), aligned.getList(destination.getSectionIndex(16)).getShort(0))
        }
    }
}
