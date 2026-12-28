package org.valkyrienskies.mod.common.world

import io.mockk.*
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.chunk.ChunkStatus
import net.minecraft.world.level.chunk.ChunkSource
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.VoxelShape
import net.minecraft.client.multiplayer.ClientChunkCache
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.Direction
import net.minecraft.world.phys.BlockHitResult
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.toWorldCoordinates
import org.valkyrienskies.mod.common.squaredDistanceToUseHit
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData
import java.util.function.Predicate
import net.minecraft.world.phys.AABB
import org.joml.Vector3d
import org.joml.Vector4d
import org.joml.Matrix4d
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.mod.common.getShipsIntersecting
import org.valkyrienskies.mod.common.getRenderShipsIntersecting
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.compat.powergrid.PowerGridWire

class ShipRaycastTest {
    companion object {
        @JvmStatic @BeforeAll fun bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
    }

    private var level = mockk<Level>(relaxed = true)
    private val ship = mockk<Ship>()
    private val chunk = mockk<LevelChunk>()
    private val queried = mutableListOf<BlockPos>()
    private val chunks = mutableListOf<Pair<Int, Int>>()
    private var loaded = true

    @BeforeEach fun setup() {
        mockkStatic(Level::squaredDistanceToUseHit)
        stubLevel()
    }

    private fun stubLevel(chunkSource: ChunkSource = mockk()) {
        every { level.shipObjectWorld } returns mockk(relaxed = true)
        every { level.getShipsIntersecting(any<AABBdc>()) } returns listOf(ship)
        every { ship.id } returns 1L
        every { ship.worldAABB } returns AABBd(100.0, 0.0, 0.0, 101.0, 1.0, 1.0)
        every { ship.worldToShip } returns Matrix4d().translation(-85.0, 0.0, 0.0)
        every { ship.shipToWorld } returns Matrix4d().translation(85.0, 0.0, 0.0)
        every { level.chunkSource } returns chunkSource
        every { chunkSource.getChunk(any(), any(), ChunkStatus.FULL, false) } answers {
            val x = firstArg<Int>(); val z = secondArg<Int>()
            chunks += x to z
            if (loaded && x == 0 && z == 0) chunk else null
        }
        every { level.getBlockState(any()) } answers {
            val pos = firstArg<BlockPos>()
            if (!loaded || pos.x shr 4 != 0 || pos.z shr 4 != 0) error("Chunk not there when requested")
            chunk.getBlockState(pos)
        }
        every { chunk.getBlockState(any()) } answers {
            val pos = firstArg<BlockPos>().immutable()
            queried += pos
            if (pos == BlockPos(15, 0, 0)) Blocks.STONE.defaultBlockState() else Blocks.AIR.defaultBlockState()
        }
        every { level.getFluidState(any()) } answers { level.getBlockState(firstArg()).fluidState }
        every { chunk.getFluidState(any()) } answers { chunk.getBlockState(firstArg()).fluidState }
        every { level.clipWithInteractionOverride(any(), any(), any(), any(), any()) } answers {
            arg<VoxelShape>(3).clip(arg(0), arg(1), arg(2))
        }
    }

    @AfterEach fun cleanup() { unmockkAll() }

    private fun ray(start: Double, end: Double, transformed: Boolean = true) = level.clipIncludeShips(
        ClipContext(Vec3(start, 0.5, 0.5), Vec3(end, 0.5, 0.5), ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, mockk<Entity>(relaxed = true)), shouldTransformHitPos = transformed, skipWorld = true)

    @Test fun `a ship hit across an unloaded padded chunk does not request missing terrain`() {
        val hit = ray(110.0, 90.0)
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(BlockPos(15, 0, 0), hit.blockPos)
        assertEquals(101.0, hit.location.x, 1e-8)
        verify(exactly = 0) { level.getBlockState(any()) }
        verify(exactly = 0) { level.getFluidState(any()) }
    }

    @Test fun `long rays only scan the segment intersecting the ship bounds`() {
        assertEquals(HitResult.Type.BLOCK, ray(1000.0, -1000.0).type)
        assertTrue(chunks.all { it.first in 0..1 && it.second == 0 })
        assertTrue(queried.all { it.x in 14..15 })
    }

    @Test fun `unloaded ship terrain produces a miss without loading chunks`() {
        loaded = false
        assertEquals(HitResult.Type.MISS, ray(110.0, 90.0).type)
        assertTrue(queried.isEmpty())
    }

    @Test fun `rays beginning inside bounds preserve local hit coordinates when requested`() {
        val hit = ray(99.5, 110.0, false)
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(15.0, hit.location.x, 1e-8)
    }

    @Test fun `clipping preserves fractional coordinates far from world origin`() {
        val offset = 30_000_000.25
        every { ship.worldAABB } returns AABBd(100.0 + offset, 0.0, 0.0, 101.0 + offset, 1.0, 1.0)
        every { ship.worldToShip } returns Matrix4d().translation(-85.0 - offset, 0.0, 0.0)
        every { ship.shipToWorld } returns Matrix4d().translation(85.0 + offset, 0.0, 0.0)
        val hit = ray(110.0 + offset, 90.0 + offset)
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(101.0 + offset, hit.location.x, 1e-8)
    }

    @Test fun `rotated ship ray keeps the local block and world hit position`() {
        val toWorld = Matrix4d().translation(100.0, 0.0, 16.0).rotateY(Math.PI / 2)
        every { ship.worldAABB } returns AABBd(100.0, 0.0, 0.0, 101.0, 1.0, 1.0)
        every { ship.worldToShip } returns toWorld.invert(Matrix4d())
        every { ship.shipToWorld } returns toWorld
        val hit = level.clipIncludeShips(ClipContext(Vec3(100.5, 0.5, -10.0), Vec3(100.5, 0.5, 10.0),
            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mockk<Entity>(relaxed = true)), skipWorld = true)
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(BlockPos(15, 0, 0), hit.blockPos)
        assertEquals(0.0, hit.location.z, 1e-8)
    }

    @Test fun `split use preserves local face and packet point and rejects lost material after clearance`() {
        val cell = BlockPos(15, 0, 0)
        val entrance = ShipPhysicalPiece(1, "test", AABBd(0.0,0.0,0.5,1.0,1.0,1.0),
            Matrix4d().translation(-15.0, 0.0, 0.0), listOf(Vector4d(0.0,0.0,1.0,-0.5)))
        val exit = ShipPhysicalPiece(1, "test", AABBd(100.0,0.0,0.0,100.5,1.0,1.0),
            Matrix4d().translation(100.0,0.0,16.0).rotateY(Math.PI / 2), listOf(Vector4d(-1.0,0.0,0.0,100.5)))
        val ships = mockk<VsiQueryableShipData<Ship>>()
        every { level.allShips } returns ships
        every { ships.getSplitPieces(1L) } returns listOf(entrance, exit)
        every { level.getShipManagingPos(cell) } returns ship
        every { level.toWorldCoordinates(any<Vec3>()) } answers { secondArg() }
        fun pick(x: Double, z: Double, dx: Double, dz: Double): BlockHitResult {
            val from = Vec3(x, .5, z)
            return level.clipIncludeShips(ClipContext(from, from.add(dx,0.0,dz),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mockk<Entity>(relaxed = true)), skipWorld = true)
        }
        val sourceEye = Vec3(3.0,.5,.75)
        val exitEye = Vec3(100.25,.5,3.0)
        val source = pick(sourceEye.x,sourceEye.z,-4.0,0.0)
        val dest = pick(exitEye.x,exitEye.z,0.0,-4.0)
        val client = mockk<ClientLevel>()
        val rawSource = client.blockHitForUse(source)
        val rawExit = client.blockHitForUse(dest)
        assertEquals(cell, rawSource.blockPos)
        assertEquals(cell, rawExit.blockPos)
        assertEquals(Direction.EAST, rawSource.direction)
        assertEquals(Direction.WEST, rawExit.direction)
        assertEquals(Vec3(16.0,.5,.75), rawSource.location)
        assertEquals(.25, rawExit.location.z, 1e-7)
        assertEquals(15.0, rawExit.location.x, 1e-7)
        assertTrue(level.squaredDistanceToUseHit(rawSource,sourceEye) < 9)
        assertTrue(level.squaredDistanceToUseHit(rawExit,exitEye) < 9)
        assertTrue(level.squaredDistanceToUseHit(rawExit,sourceEye) > 9000)
        assertTrue(level.squaredDistanceToUseHit(rawSource,exitEye) > 9000)
        assertEquals(HitResult.Type.MISS,pick(3.0,.25,-4.0,0.0).type)
        assertEquals(HitResult.Type.MISS,pick(100.75,3.0,0.0,-4.0).type)
        every { ships.getSplitPieces(1L) } returns emptyList()
        every { ship.shipToWorld } returns exit.shipToWorld
        every { ship.worldToShip } returns exit.worldToShip
        every { ship.worldAABB } returns AABBd(100.0,0.0,0.0,101.0,1.0,1.0)
        assertEquals(HitResult.Type.MISS,pick(3.0,.75,-4.0,0.0).type)
        assertEquals(cell,pick(100.75,3.0,0.0,-4.0).blockPos)
        assertTrue(level.squaredDistanceToUseHit(rawSource,sourceEye) > 9000)
        assertTrue(level.squaredDistanceToUseHit(rawSource,exitEye) < 9)
    }

    @Test fun `water surface before a submerged slab wins the same cell hit comparison`() {
        val slab = Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true)
        every { chunk.getBlockState(BlockPos(15, 0, 0)) } returns slab
        val hit = level.clipIncludeShips(ClipContext(Vec3(100.5, 4.0, 0.5), Vec3(100.5, -4.0, 0.5),
            ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, mockk<Entity>(relaxed = true)), skipWorld = true)
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(BlockPos(15, 0, 0), hit.blockPos)
        assertEquals(8.0 / 9.0, hit.location.y, 1e-7)
    }

    @Test fun `client clipping uses the same interpolated bounds as its ray transform`() {
        val client = mockk<ClientLevel>(relaxed = true)
        level = client
        stubLevel(mockk<ClientChunkCache>())
        val clientShip = mockk<ClientShip>()
        every { client.isClientSide() } returns true
        every { level.getShipsIntersecting(any<AABBdc>()) } returns emptyList()
        every { client.getRenderShipsIntersecting(any<AABBdc>()) } returns listOf(clientShip)
        every { clientShip.id } returns 1
        every { clientShip.worldAABB } returns AABBd(100.0, 0.0, 0.0, 101.0, 1.0, 1.0)
        every { clientShip.renderAABB } returns AABBd(120.0, 0.0, 0.0, 121.0, 1.0, 1.0)
        every { clientShip.renderTransform.worldToShip } returns Matrix4d().translation(-105.0, 0.0, 0.0)
        every { clientShip.renderTransform.shipToWorld } returns Matrix4d().translation(105.0, 0.0, 0.0)
        val hit = RayQuery.frame(0.5f) { ray(125.0, 116.0) }
        assertEquals(HitResult.Type.BLOCK, hit.type)
        assertEquals(121.0, hit.location.x, 1e-8)
    }

    @Test fun `overhanging ship outlines preserve local hits and cannot hide a closer target`() {
        val client = mockk<ClientLevel>(relaxed = true)
        level = client
        stubLevel(mockk<ClientChunkCache>())
        val from = Vec3(100.5, 1.25, 4.0)
        val to = Vec3(100.5, 1.25, -2.0)
        val pos = BlockPos(15, 0, 0)
        val local = BlockHitResult(Vec3(15.5, 1.25, 1.0), Direction.SOUTH, pos, false)
        every { level.getShipsIntersecting(any<AABBdc>()) } answers {
            if (secondArg<AABBdc>().intersectsAABB(AABBd(ship.worldAABB))) listOf(ship) else emptyList()
        }

        val hit = client.clipShipOutlines(from, to, null) { a, b ->
            assertEquals(15.5, a.x)
            assertEquals(15.5, b.x)
            local
        }
        assertNotNull(hit)
        assertEquals(Vec3(100.5, 1.25, 1.0), hit!!.location)
        assertSame(local, client.blockHitForUse(hit))
        val wall = BlockHitResult(Vec3(100.5, 1.25, 2.0), Direction.SOUTH, BlockPos(100, 1, 1), false)
        assertNull(client.clipShipOutlines(from, to, wall) { _, _ -> local })
        assertNull(client.clipShipOutlines(from, to, null) { _, _ -> null })
    }

    @Test fun `client entity picks use rendered bounds and return a world hit`() {
        val client = mockk<ClientLevel>(relaxed = true)
        val ship = mockk<ClientShip>()
        val shooter = mockk<Entity>(relaxed = true)
        val target = mockk<Entity>(relaxed = true)
        val wire = mockk<Entity>(moreInterfaces = arrayOf(PowerGridWire::class))
        every { wire.isSpectator } returns false
        val filter = Predicate<Entity> { it === target }
        every { client.isClientSide() } returns true
        every { client.getRenderShipsIntersecting(any()) } returns listOf(ship)
        every { (client as Level).allShips.getSplitPieces(1L) } returns emptyList()
        every { ship.id } returns 1L
        every { ship.renderTransform.worldToShip } returns Matrix4d().translation(-105.0, 0.0, 0.0)
        every { ship.renderTransform.shipToWorld } returns Matrix4d().translation(105.0, 0.0, 0.0)
        every { ship.renderTransform.shipToWorldScaling } returns Vector3d(1.0)
        every { target.boundingBox } returns AABB(15.0, 0.0, 0.0, 16.0, 1.0, 1.0)
        every { target.pickRadius } returns 0f
        every { target.rootVehicle } returns target
        every { shooter.rootVehicle } returns shooter
        every { client.getEntities(shooter, any(), any<Predicate<Entity>>()) } answers {
            val query = thirdArg<Predicate<Entity>>()
            assertTrue(query.test(wire))
            assertFalse(query.test(shooter))
            if (secondArg<AABB>().contains(15.5, 0.5, 0.5) && query.test(target)) listOf(target) else emptyList()
        }
        val from = Vec3(125.0, 0.5, 0.5)
        val to = Vec3(116.0, 0.5, 0.5)
        val hit = RayQuery.frame(0.5f) {
            RayQuery.crosshairCall {
                RayQuery.entityQuery {
                    client.raytraceEntities(shooter, from, to, AABB(from, to).inflate(1.0), filter, 81.0)
                }
            }
        }
        assertSame(target, hit?.entity)
        assertEquals(Vec3(121.0, 0.5, 0.5), hit?.location)
    }
}
