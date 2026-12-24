package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import net.minecraft.SharedConstants
import net.minecraft.core.Direction
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.Ship
import kotlin.math.sqrt

class PistonEntityPushTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private fun ship(transform: Matrix4d) = mockk<Ship> {
        every { shipToWorld } returns transform
    }

    @Test
    fun `diagonal movement rotates and scales the already limited piston displacement`() {
        val entity = mockk<Entity>()
        val source = ship(Matrix4d().translation(-28669952.0, 128.0, 12290048.0).rotateY(Math.PI / 4).scale(2.0))
        val limited = Vec3(.51, 0.0, 0.0)
        PistonEntityPush.withShip(entity, source) {
            val movement = PistonEntityPush.worldMovement(entity, limited)
            assertEquals(1.02, movement.length(), 1e-9)
            assertEquals(.51 * sqrt(2.0), movement.x, 1e-9)
            assertEquals(-movement.x, movement.z, 1e-9)
            assertSame(Vec3.ZERO, PistonEntityPush.worldMovement(entity, Vec3.ZERO))
        }
        assertSame(limited, PistonEntityPush.worldMovement(entity, limited))
    }

    @Test
    fun `nested or failed pushes cannot change another entity or the next move`() {
        val outer = mockk<Entity>()
        val inner = mockk<Entity>()
        val rotated = ship(Matrix4d().rotateZ(Math.PI / 2))
        val scaled = ship(Matrix4d().scale(2.0))
        val step = Vec3(.3, 0.0, 0.0)
        PistonEntityPush.withShip(outer, rotated) {
            assertSame(step, PistonEntityPush.worldMovement(inner, step))
            assertThrows(IllegalStateException::class.java) {
                PistonEntityPush.withShip(inner, scaled) {
                    assertEquals(.6, PistonEntityPush.worldMovement(inner, step).x, 1e-9)
                    error("Interrupted move")
                }
            }
            assertEquals(.3, PistonEntityPush.worldMovement(outer, step).y, 1e-9)
        }
        assertSame(step, PistonEntityPush.worldMovement(outer, step))
        assertSame(step, PistonEntityPush.worldMovement(inner, step))
    }

    @Test
    fun `slime launches along the signed world axis while retaining transverse velocity`() {
        val source = ship(Matrix4d().rotateZ(Math.PI / 4).scale(2.5))
        val velocity = Vec3(.6, -.2, .4)
        val axis = Vec3(-1.0, -1.0, 0.0).normalize()
        val tangent = Vec3(1.0, -1.0, 0.0).normalize()
        val launched = PistonEntityPush.slimeVelocity(source, Direction.WEST, velocity)
        assertEquals(1.0, launched.dot(axis), 1e-9)
        assertEquals(velocity.dot(tangent), launched.dot(tangent), 1e-9)
        assertEquals(velocity.z, launched.z, 1e-9)
    }

    @Test
    fun `rotated slime does not launch entities in the corners of its search box`() {
        val sweep = PistonSweep(AABB(-.5, -.5, -.5, .5, .5, .5), Matrix4d().rotateY(Math.PI / 4))
        assertFalse(sweep.intersects(AABB(.54, -.5, .54, .68, .5, .68)))
        assertTrue(sweep.intersects(AABB(.54, -.5, -.1, .68, .5, .1)))
    }
}
