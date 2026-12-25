package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.shapes.Shapes
import org.joml.Matrix4d
import org.joml.Vector3d
import org.joml.primitives.AABBi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.Ship

class PistonShipPushTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val level = mockk<Level> {
        every { getChunkForCollisions(any(), any()) } returns null
    }
    private val cell = Vector3d(-28669952.0, 128.0, 12290048.0)
    private val sweep = AABB(-.5, -.5, -.5, .5, .5, .5)

    private fun ship(transform: Matrix4d): Ship {
        val ship = mockk<Ship>()
        every { ship.shipAABB } returns null
        every { ship.shipToWorld } returns transform
        every { ship.worldToShip } returns transform.invert(Matrix4d())
        return ship
    }

    private fun collision(vararg bounds: AABB) {
        every { level.getBlockCollisions(null, any()) } returns bounds.map {
            Shapes.create(it).move(cell.x, cell.y, cell.z)
        }
    }

    @Test
    fun `tiny ships only scan the occupied hull`() {
        val target = ship(Matrix4d().scaling(.0001))
        every { target.shipAABB } returns AABBi(-1, -1, -1, 1, 1, 1)
        every { level.getBlockCollisions(null, AABB(-2.0, -2.0, -2.0, 2.0, 2.0, 2.0)) } returns listOf(Shapes.block())
        assertEquals(Vector3d(), PistonShipPush.findContact(level, null, target, sweep, Vector3d()))
    }

    @Test
    fun `physics solids transmit a push where their outline touches but decorations do not`() {
        val target = ship(Matrix4d())
        collision()
        val chunk = mockk<BlockGetter>()
        every { level.getChunkForCollisions(0, 0) } returns chunk
        every { chunk.getBlockState(any()) } returns Blocks.AIR.defaultBlockState()
        val front = AABB(0.0, -.95, 0.0, 1.0, .05, 1.0)
        val center = Vector3d(.5, -.5, .5)
        for (block in listOf(Blocks.OAK_SIGN, Blocks.STONE_PRESSURE_PLATE, Blocks.TORCH, Blocks.OAK_BUTTON)) {
            every { chunk.getBlockState(BlockPos.ZERO) } returns block.defaultBlockState()
            val expected = if (block == Blocks.OAK_SIGN || block == Blocks.STONE_PRESSURE_PLATE) Vector3d(.5, .0, .5) else null
            assertEquals(expected, PistonShipPush.findContact(level, null, target, front, center), block.toString())
            assertNull(PistonShipPush.findContact(level, null, target, front.move(0.0, -.1, 0.0), center))
        }
    }

    @Test
    fun `the hollow part of a ship does not transmit force`() {
        val target = ship(Matrix4d().translation(-cell.x, -cell.y, -cell.z))
        collision()
        assertNull(PistonShipPush.findContact(level, null, target, sweep, Vector3d()))
    }

    @Test
    fun `touching a side is not a push and the front skin can reach the occupied half of a slab`() {
        val target = ship(Matrix4d().translation(-cell.x, -cell.y, -cell.z))
        val upward = sweep.expandTowards(0.0, .05, 0.0)
        collision(AABB(-.5, 1.0, -.5, .5, 1.5, .5))
        assertNull(PistonShipPush.findContact(level, null, target, upward, Vector3d()))
        collision(AABB(-.5, .5, -.5, .5, 1.0, .5))
        assertNull(PistonShipPush.findContact(level, null, target, sweep, Vector3d()))
        val point = PistonShipPush.findContact(level, null, target, upward, Vector3d())!!
        assertEquals(0.0, point.distance(0.0, .5, 0.0), 1e-6)
    }

    @Test
    fun `a rotated target only receives force where a collision box crosses the sweep`() {
        val target = ship(Matrix4d().rotateY(Math.PI / 4).translate(-cell.x, -cell.y, -cell.z))
        collision(AABB(.54, -.5, .54, .68, .5, .68))
        assertNull(PistonShipPush.findContact(level, null, target, sweep, Vector3d()))
        collision(AABB(.1, -.5, .1, .3, .5, .3))
        val point = PistonShipPush.findContact(level, null, target, sweep, Vector3d())!!
        assertEquals(.02, point.lengthSquared(), 1e-6)
    }

    @Test
    fun `a rotated scaled source chooses the nearest real contact across multiple boxes`() {
        val source = ship(Matrix4d().rotateY(Math.PI / 4).scale(2.0))
        val target = ship(Matrix4d().translation(-cell.x, -cell.y, -cell.z))
        collision(AABB(1.1, -.2, 1.1, 1.4, .2, 1.4))
        assertNull(PistonShipPush.findContact(level, source, target, sweep, Vector3d()))
        collision(AABB(.8, -.2, -.3, 1.0, .2, .3), AABB(-.75, -.2, -.1, -.6, .2, .1))
        val point = PistonShipPush.findContact(level, source, target, sweep, Vector3d())!!
        assertEquals(0.0, point.distance(-.6, 0.0, 0.0), 1e-6)
    }
}
