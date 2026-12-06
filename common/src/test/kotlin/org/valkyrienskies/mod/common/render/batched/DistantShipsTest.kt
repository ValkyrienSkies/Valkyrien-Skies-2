package org.valkyrienskies.mod.common.render.batched

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongList
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.SectionPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.chunk.LevelChunkSection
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
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots
import org.valkyrienskies.mod.common.networking.DistantShipTransforms
import org.valkyrienskies.mod.common.shipObjectWorld
import java.util.function.LongSupplier
import java.util.function.Predicate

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
        VSGameConfig.CLIENT.DistantShips.renderDistantShips = prevRenderDistantShips
        VSGameConfig.CLIENT.DistantShips.shipRenderDistance = prevShipRenderDistance
        unmockkAll()
    }

    private fun fakeLevel(): ClientLevel {
        val shipWorld = mockk<VsiClientShipWorld>(relaxed = true)
        every { shipWorld.loadedShips.getById(any()) } returns null
        val level = mockk<ClientLevel>(relaxed = true, moreInterfaces = arrayOf(IShipObjectWorldClientProvider::class))
        every { level.minBuildHeight } returns 0
        every { level.shipObjectWorld } returns shipWorld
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
}
