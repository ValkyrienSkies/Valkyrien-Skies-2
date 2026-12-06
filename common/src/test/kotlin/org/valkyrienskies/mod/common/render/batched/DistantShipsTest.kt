package org.valkyrienskies.mod.common.render.batched

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongList
import net.minecraft.SharedConstants
import net.minecraft.Util
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.Holder
import net.minecraft.core.IdMap
import net.minecraft.core.Registry
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import org.joml.Matrix4d
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.primitives.AABBdc
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.world.VsiClientShipWorld
import org.valkyrienskies.mod.common.IShipObjectWorldClientProvider
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots
import org.valkyrienskies.mod.common.networking.DistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketDistantShip
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.DimensionIdProvider
import java.util.Optional
import java.util.concurrent.Executor
import java.util.function.LongSupplier
import java.util.function.Predicate
import java.util.stream.Stream

class DistantShipsTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private var prevRenderDistantShips = true
    private var prevShipRenderDistance = 0

    @BeforeEach
    fun setUp() {
        prevRenderDistantShips = VSGameConfig.CLIENT.DistantShips.renderDistantShips
        prevShipRenderDistance = VSGameConfig.CLIENT.DistantShips.shipRenderDistance
        VSGameConfig.CLIENT.DistantShips.renderDistantShips = true
        VSGameConfig.CLIENT.DistantShips.shipRenderDistance = 0
        DistantShips.clear()
        mockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
    }

    @AfterEach
    fun tearDown() {
        DistantShips.clear()
        DistantShips.decodeExecutor = Util.backgroundExecutor()
        DistantShips.clientExecutor = null
        VSGameConfig.CLIENT.DistantShips.renderDistantShips = prevRenderDistantShips
        VSGameConfig.CLIENT.DistantShips.shipRenderDistance = prevShipRenderDistance
        unmockkAll()
    }

    private fun fakeBiomeRegistry(): Registry<Biome> {
        val biome = mockk<Biome>(relaxed = true)
        val plainsHolder = mockk<Holder.Reference<Biome>>(relaxed = true)
        every { plainsHolder.value() } returns biome
        val idMap = object : IdMap<Holder<Biome>> {
            override fun getId(value: Holder<Biome>): Int = if (value === plainsHolder) 0 else -1
            override fun byId(index: Int): Holder<Biome>? = if (index == 0) plainsHolder else null
            override fun size(): Int = 1
            override fun iterator(): MutableIterator<Holder<Biome>> = mutableListOf<Holder<Biome>>(plainsHolder).iterator()
        }
        val biomes = mockk<Registry<Biome>>(relaxed = true)
        every { biomes.getHolder(Biomes.PLAINS) } returns Optional.of(plainsHolder)
        every { biomes.asHolderIdMap() } returns idMap
        every { biomes.holders() } answers { Stream.of(plainsHolder) }
        return biomes
    }

    private fun realEncodedSnapshot(biomes: Registry<Biome>, block: Block): ByteArray {
        val states = PalettedContainer(
            Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(), PalettedContainer.Strategy.SECTION_STATES
        )
        states.set(1, 2, 3, block.defaultBlockState())
        val biomeContainer = PalettedContainer(
            biomes.asHolderIdMap(), biomes.getHolder(Biomes.PLAINS).get(), PalettedContainer.Strategy.SECTION_BIOMES
        )
        val section = LevelChunkSection(states, biomeContainer)
        return DistantShipSnapshots.encode(listOf(DistantShipSnapshots.Section(0, 4, 0, section, null, null)))
    }

    private fun fakeLevel(): ClientLevel {
        val shipWorld = mockk<VsiClientShipWorld>(relaxed = true)
        every { shipWorld.loadedShips.getById(any()) } returns null
        val level = mockk<ClientLevel>(
            relaxed = true,
            moreInterfaces = arrayOf(IShipObjectWorldClientProvider::class, DimensionIdProvider::class)
        )
        every { level.minBuildHeight } returns 0
        every { level.shipObjectWorld } returns shipWorld
        every { (level as DimensionIdProvider).dimensionId } returns "minecraft:dimension:minecraft:overworld"
        return level
    }

    private fun makeShip(id: Long, sectionCount: Int, revision: Int = 1, posX: Double = 0.0): DistantShipRenderObject {
        val ship = DistantShipRenderObject(id, "minecraft:dimension:minecraft:overworld")
        val transform = DoubleArray(DistantShipTransforms.SIZE)
        transform[DistantShipTransforms.POSITION] = posX
        transform[DistantShipTransforms.ROTATION + 3] = 1.0
        transform[DistantShipTransforms.SCALING] = 1.0
        transform[DistantShipTransforms.SCALING + 1] = 1.0
        transform[DistantShipTransforms.SCALING + 2] = 1.0
        ship.setTransform(transform, 0)
        setShipSnapshot(ship, revision, sectionCount)
        ship.updatePose(0)
        return ship
    }

    private fun setShipSnapshot(ship: DistantShipRenderObject, revision: Int, sectionCount: Int) {
        val blocks = Long2ObjectOpenHashMap<LevelChunkSection>()
        val dummySection = mockk<LevelChunkSection>(relaxed = true)
        for (i in 0 until sectionCount) {
            blocks.put(SectionPos.asLong(i, 4, 0), dummySection)
        }
        val decoded = DistantShipSnapshots.Decoded(blocks, Long2ObjectOpenHashMap(), Long2ObjectOpenHashMap())
        ship.setSnapshot(revision, intArrayOf(0, 64, 0, 15, 79, 15), decoded)
    }

    private fun fakeStepCompiler(
        clock: FakeClock? = null,
        nanosPerSection: Long = 0L,
        onSection: ((Long, Long) -> Unit)? = null
    ): DistantShipRenderObject.SectionStepCompiler {
        val translucentIndex = ShipSectionMesh.layerIndex(RenderType.translucent())
        val translucentMask = 1 shl translucentIndex
        return DistantShipRenderObject.SectionStepCompiler { _, ship, sections: LongList, startIndex, targetMesh, maxSections, deadlineNanos, allowFirst ->
            var compiled = 0
            while (startIndex + compiled < sections.size && compiled < maxSections) {
                if ((compiled > 0 || !allowFirst) && clock != null && clock.now >= deadlineNanos) {
                    break
                }
                val secPos = sections.getLong(startIndex + compiled)
                val upload = ShipSectionCompiler.SectionUpload()
                upload.layerMask = translucentMask
                upload.sortedMesh = null
                upload.minX = 0f
                upload.minY = 64f
                upload.minZ = 0f
                upload.maxX = 16f
                upload.maxY = 80f
                upload.maxZ = 16f
                targetMesh.putSection(secPos, SectionPos.x(secPos) shl 4, SectionPos.y(secPos) shl 4, SectionPos.z(secPos) shl 4, upload)
                clock?.advance(nanosPerSection)
                onSection?.invoke(ship.id, secPos)
                compiled++
            }
            compiled
        }
    }

    private class FakeClock(var now: Long = 0L) : LongSupplier {
        override fun getAsLong(): Long = now
        fun advance(delta: Long) {
            now += delta
        }
    }

    @Test
    fun `switching render levels preserves distant ships for the main level`() {
        val levelA = fakeLevel()
        val levelB = fakeLevel()
        val ship = makeShip(1L, 4)
        DistantShips.putForTest(levelA, ship)

        val out = ArrayList<BatchedShipDrawable>()
        val loaded = Long2ObjectOpenHashMap<ShipRenderObject>()

        DistantShips.collect(levelA, loaded, out)
        assertEquals(listOf(ship), out)

        out.clear()
        DistantShips.collect(levelB, loaded, out)
        assertTrue(out.isEmpty())

        out.clear()
        DistantShips.collect(levelA, loaded, out)
        assertEquals(listOf(ship), out)

        DistantShips.releaseLevel(levelA)
        out.clear()
        DistantShips.collect(levelA, loaded, out)
        assertTrue(out.isEmpty())
    }

    @Test
    fun `distant ship mesh builds respect per-frame section budget`() {
        val level = fakeLevel()
        val ship = makeShip(10L, 40)
        DistantShips.putForTest(level, ship)

        val clock = FakeClock()
        val compiledPerFrame = mutableListOf<Int>()
        val compiler = fakeStepCompiler { _, _ ->
            compiledPerFrame[compiledPerFrame.lastIndex] = compiledPerFrame.last() + 1
        }
        val loaded = Long2ObjectOpenHashMap<ShipRenderObject>()
        val out = ArrayList<BatchedShipDrawable>()

        compiledPerFrame.add(0)
        DistantShips.collect(level, loaded, out)
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 1)
        assertEquals(16, compiledPerFrame[0])
        assertNull(ship.getMesh())
        assertTrue(ship.needsMesh())

        compiledPerFrame.add(0)
        out.clear()
        DistantShips.collect(level, loaded, out)
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 2)
        assertEquals(16, compiledPerFrame[1])
        assertNull(ship.getMesh())

        compiledPerFrame.add(0)
        out.clear()
        DistantShips.collect(level, loaded, out)
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 3)
        assertEquals(8, compiledPerFrame[2])
        assertNotNull(ship.getMesh())
        assertFalse(ship.needsMesh())
        assertEquals(40, ship.getMesh().sections.size)
    }

    @Test
    fun `distant ship mesh builds respect per-frame time budget`() {
        val level = fakeLevel()
        val ship = makeShip(11L, 10)
        DistantShips.putForTest(level, ship)

        val clock = FakeClock()
        var builtInFrame1 = 0
        val compiler = fakeStepCompiler(clock, 1_500_000L) { _, _ -> builtInFrame1++ }
        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 1)

        assertEquals(2, builtInFrame1)
        assertNull(ship.getMesh())
        assertTrue(ship.isBuildInProgress)
    }

    @Test
    fun `visible ships are built before offscreen ships and offscreen work is capped`() {
        val level = fakeLevel()
        val offscreen = makeShip(1L, 10, posX = 1000.0)
        val visible = makeShip(2L, 4, posX = 100.0)
        DistantShips.putForTest(level, offscreen)
        DistantShips.putForTest(level, visible)

        val buildOrder = mutableListOf<Long>()
        val clock = FakeClock()
        val compiler = fakeStepCompiler(clock, 10_000L) { id, _ -> buildOrder.add(id) }

        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(
            level,
            Predicate { aabb: AABBdc -> aabb.minX() < 500.0 },
            clock,
            compiler,
            0.0, 64.0, 0.0,
            1
        )

        assertNotNull(visible.getMesh())
        assertNull(offscreen.getMesh())
        assertEquals(listOf(2L, 2L, 2L, 2L, 1L, 1L, 1L, 1L), buildOrder)

        DistantShips.clear()
        val busyVisible = makeShip(3L, 20, posX = 50.0)
        val waitingOffscreen = makeShip(4L, 10, posX = 1000.0)
        DistantShips.putForTest(level, waitingOffscreen)
        DistantShips.putForTest(level, busyVisible)
        buildOrder.clear()

        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(
            level,
            Predicate { aabb: AABBdc -> aabb.minX() < 500.0 },
            clock,
            compiler,
            0.0, 64.0, 0.0,
            2
        )
        assertEquals(16, buildOrder.size)
        assertTrue(buildOrder.all { it == 3L })
        assertFalse(waitingOffscreen.isBuildInProgress)
    }

    @Test
    fun `previous mesh stays visible during incremental rebuild and superseding snapshot cancels stale staging`() {
        val level = fakeLevel()
        val ship = makeShip(20L, 4, revision = 1)
        DistantShips.putForTest(level, ship)
        val clock = FakeClock()
        val compiler = fakeStepCompiler()

        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 1)
        val mesh1 = ship.getMesh()
        assertNotNull(mesh1)
        assertFalse(mesh1.isEmpty)

        setShipSnapshot(ship, revision = 2, sectionCount = 25)
        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 2)
        assertSame(mesh1, ship.getMesh())
        assertFalse(mesh1.isEmpty)
        assertTrue(ship.isBuildInProgress)

        setShipSnapshot(ship, revision = 3, sectionCount = 10)
        assertSame(mesh1, ship.getMesh())
        assertFalse(ship.isBuildInProgress)

        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(level, Predicate { true }, clock, compiler, 0.0, 64.0, 0.0, 3)
        val mesh3 = ship.getMesh()
        assertNotNull(mesh3)
        assertNotSame(mesh1, mesh3)
        assertEquals(10, mesh3.sections.size)
        assertTrue(mesh1.isEmpty)
    }

    @Test
    fun `client decodes distant snapshots off-thread and ignores stale completions`() {
        val level = fakeLevel()
        val biomes = fakeBiomeRegistry()
        val queuedDecodes = ArrayDeque<Runnable>()
        DistantShips.decodeExecutor = Executor { queuedDecodes.addLast(it) }
        DistantShips.clientExecutor = Executor { it.run() }

        val transform = DoubleArray(DistantShipTransforms.SIZE).apply {
            this[DistantShipTransforms.ROTATION + 3] = 1.0
            this[DistantShipTransforms.SCALING] = 1.0
            this[DistantShipTransforms.SCALING + 1] = 1.0
            this[DistantShipTransforms.SCALING + 2] = 1.0
        }
        val aabb = intArrayOf(0, 64, 0, 15, 79, 15)
        val dim = "minecraft:dimension:minecraft:overworld"

        val snapRev1 = realEncodedSnapshot(biomes, Blocks.STONE)
        val snapRev2 = realEncodedSnapshot(biomes, Blocks.GLASS)
        DistantShips.onShip(level, biomes, PacketDistantShip(77L, dim, 1, aabb, transform, 4, snapRev1))
        DistantShips.onShip(level, biomes, PacketDistantShip(77L, dim, 2, aabb, transform, 4, snapRev2))

        assertEquals(2, queuedDecodes.size)
        val preOut = ArrayList<BatchedShipDrawable>()
        DistantShips.collect(level, Long2ObjectOpenHashMap(), preOut)
        assertTrue(preOut.isEmpty())

        val decodeRev1 = queuedDecodes.removeFirst()
        val decodeRev2 = queuedDecodes.removeFirst()
        decodeRev2.run()
        decodeRev1.run()

        val collected = ArrayList<BatchedShipDrawable>()
        DistantShips.collect(level, Long2ObjectOpenHashMap(), collected)
        assertEquals(1, collected.size)
        val ship = collected[0] as DistantShipRenderObject
        assertTrue(ship.hasSnapshot())
        assertEquals(2, ship.revision())

        val snapRev3 = realEncodedSnapshot(biomes, Blocks.STONE)
        DistantShips.onShip(level, biomes, PacketDistantShip(88L, dim, 3, aabb, transform, 4, snapRev3))
        assertEquals(1, queuedDecodes.size)
        DistantShips.onRemove(PacketRemoveDistantShips(longArrayOf(88L)))
        queuedDecodes.removeFirst().run()

        collected.clear()
        DistantShips.collect(level, Long2ObjectOpenHashMap(), collected)
        assertEquals(listOf(77L), collected.map { (it as DistantShipRenderObject).id })
    }

    @Test
    fun `pose blending rebases center of mass jumps without wobble`() {
        val ship = DistantShipRenderObject(42L, "minecraft:dimension:minecraft:overworld")
        val rot0 = Quaterniond().rotateY(Math.PI / 2.0)
        val scale0 = Vector3d(2.0, 1.5, 0.5)
        val com0 = Vector3d(1.0, 2.0, 3.0)
        val pos0 = Vector3d(10.0, 20.0, 30.0)
        val initial = DoubleArray(DistantShipTransforms.SIZE).apply {
            this[DistantShipTransforms.POSITION] = pos0.x
            this[DistantShipTransforms.POSITION + 1] = pos0.y
            this[DistantShipTransforms.POSITION + 2] = pos0.z
            this[DistantShipTransforms.ROTATION] = rot0.x
            this[DistantShipTransforms.ROTATION + 1] = rot0.y
            this[DistantShipTransforms.ROTATION + 2] = rot0.z
            this[DistantShipTransforms.ROTATION + 3] = rot0.w
            this[DistantShipTransforms.SCALING] = scale0.x
            this[DistantShipTransforms.SCALING + 1] = scale0.y
            this[DistantShipTransforms.SCALING + 2] = scale0.z
            this[DistantShipTransforms.POSITION_IN_MODEL] = com0.x
            this[DistantShipTransforms.POSITION_IN_MODEL + 1] = com0.y
            this[DistantShipTransforms.POSITION_IN_MODEL + 2] = com0.z
        }
        ship.setTransform(initial, 0)
        ship.updatePose(1L, 0L)

        val probe = Vector3d(7.0, 5.0, -2.0)
        val expectedWorld = ship.renderShipToWorld().transformPosition(Vector3d(probe))

        val com1 = Vector3d(9.0, -4.0, 6.0)
        val delta = Vector3d(com1).sub(com0).mul(scale0)
        rot0.transform(delta)
        val pos1 = Vector3d(pos0).add(delta)
        val rot1 = Quaterniond().rotateY(Math.PI * 0.75)
        val next = DoubleArray(DistantShipTransforms.SIZE).apply {
            this[DistantShipTransforms.POSITION] = pos1.x
            this[DistantShipTransforms.POSITION + 1] = pos1.y
            this[DistantShipTransforms.POSITION + 2] = pos1.z
            this[DistantShipTransforms.ROTATION] = rot1.x
            this[DistantShipTransforms.ROTATION + 1] = rot1.y
            this[DistantShipTransforms.ROTATION + 2] = rot1.z
            this[DistantShipTransforms.ROTATION + 3] = rot1.w
            this[DistantShipTransforms.SCALING] = scale0.x
            this[DistantShipTransforms.SCALING + 1] = scale0.y
            this[DistantShipTransforms.SCALING + 2] = scale0.z
            this[DistantShipTransforms.POSITION_IN_MODEL] = com1.x
            this[DistantShipTransforms.POSITION_IN_MODEL + 1] = com1.y
            this[DistantShipTransforms.POSITION_IN_MODEL + 2] = com1.z
        }
        ship.blendTo(next, 0, 1000L, 0L)

        ship.updatePose(2L, 0L)
        val worldAt0 = ship.renderShipToWorld().transformPosition(Vector3d(probe))
        assertEquals(expectedWorld.x, worldAt0.x, 1e-9)
        assertEquals(expectedWorld.y, worldAt0.y, 1e-9)
        assertEquals(expectedWorld.z, worldAt0.z, 1e-9)
        assertEquals(com1.x, ship.renderPositionInModel().x(), 1e-9)

        val fixedRotNext = next.clone().apply {
            this[DistantShipTransforms.ROTATION] = rot0.x
            this[DistantShipTransforms.ROTATION + 1] = rot0.y
            this[DistantShipTransforms.ROTATION + 2] = rot0.z
            this[DistantShipTransforms.ROTATION + 3] = rot0.w
        }
        ship.setTransform(initial, 0)
        ship.blendTo(fixedRotNext, 0, 1000L, 0L)
        for ((frameIdx, nanos) in listOf(0L, 250L, 500L, 750L, 1000L).withIndex()) {
            ship.updatePose(10L + frameIdx, nanos)
            val worldAtT = ship.renderShipToWorld().transformPosition(Vector3d(probe))
            assertEquals(expectedWorld.x, worldAtT.x, 1e-9)
            assertEquals(expectedWorld.y, worldAtT.y, 1e-9)
            assertEquals(expectedWorld.z, worldAtT.z, 1e-9)
        }
    }

    @Test
    fun `section updates rebuild only the changed sections and their neighbours in place`() {
        val level = fakeLevel()
        val ship = makeShip(20L, 10)
        DistantShips.putForTest(level, ship)
        val compiler = fakeStepCompiler()
        DistantShips.collect(level, Long2ObjectOpenHashMap(), ArrayList())
        DistantShips.buildPendingMeshes(level, Predicate { true }, FakeClock(), compiler, 0.0, 64.0, 0.0, 1)
        val mesh = ship.getMesh()
        assertNotNull(mesh)

        val changed = Long2ObjectOpenHashMap<LevelChunkSection>()
        changed.put(SectionPos.asLong(5, 4, 0), mockk(relaxed = true))
        val decoded = DistantShipSnapshots.Decoded(changed, Long2ObjectOpenHashMap(), Long2ObjectOpenHashMap())
        decoded.sections.add(SectionPos.asLong(5, 4, 0))
        ship.applySections(2, intArrayOf(0, 64, 0, 15, 79, 15), decoded, longArrayOf(SectionPos.asLong(9, 4, 0)))
        assertEquals(2, ship.revision())
        assertTrue(ship.needsMesh())

        val rebuilt = mutableListOf<Int>()
        val recording = fakeStepCompiler { _, secPos -> rebuilt.add(SectionPos.x(secPos)) }
        DistantShips.buildPendingMeshes(level, Predicate { true }, FakeClock(), recording, 0.0, 64.0, 0.0, 2)
        assertEquals(listOf(4, 5, 6, 8, 9), rebuilt.sorted())
        assertSame(mesh, ship.getMesh())
        assertFalse(ship.needsMesh())
    }
}
