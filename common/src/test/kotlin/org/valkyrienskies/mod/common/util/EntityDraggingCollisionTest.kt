package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import net.minecraft.SharedConstants
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4d
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.primitives.AABBi
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.properties.ShipTransform

class EntityDraggingCollisionTest {
    companion object {
        @JvmStatic @BeforeAll fun bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
    }

    @Test fun `a reset pose on a rocking deck keeps the previous sneaking contact`() {
        fun pose(angle: Double, offset: Double = 0.0): ShipTransform {
            val rotation = Quaterniond().rotateX(angle)
            val matrix = Matrix4d().translation(0.0, 0.0, offset).rotate(rotation)
            val inverse = matrix.invert(Matrix4d())
            val pose = mockk<ShipTransform>()
            every { pose.rotation } returns rotation
            every { pose.scaling } returns Vector3d(1.0)
            every { pose.toModel } returns inverse
            every { pose.toWorld } returns matrix
            every { pose.worldToShip } returns inverse
            every { pose.shipToWorld } returns matrix
            return pose
        }
        val level = mockk<Level>()
        val player = mockk<Player>()
        val ship = mockk<Ship>()
        every { ship.shipAABB } returns AABBi(-3, 0, -3, 3, 1, 3)
        val feet = AABB(-0.3, 1.0, 2.4974, 0.3, 2.5, 3.0974)
        val deck = Shapes.create(AABB(-2.5, 0.0, -2.5, 2.5, 1.0, 2.5))
        every { level.getBlockCollisions(player, any()) } returns listOf(deck)
        every { level.noCollision(player, any()) } returns true
        every { player.level() } returns level
        every { player.position() } returns Vec3(0.0, 1.0, 2.7974)
        every { player.boundingBox } returns feet
        every { player.maxUpStep() } returns 0.6f
        val current = pose(-0.005)
        every { ship.transform } returns current
        every { ship.prevTickTransform } returns current
        val movement = Vector3d()
        fun adjust(last: ShipTransform?) =
            EntityDragger.keepSneakingPlayerOnShip(player, ship, movement, null, null, last)
        assertSame(movement, adjust(null))
        assertSame(movement, adjust(pose(0.0, 10.0)))
        val previous = pose(0.0)
        val corrected = adjust(previous)
        val landed = feet.move(corrected.x(), corrected.y(), corrected.z())
        val support = ShipCollisionQuery()
        support.addShip(current.shipToWorld).addBox(-2.5, 0.0, -2.5, 2.5, 1.0, 2.5)
        assertTrue(support.hasStandingSupport(landed.minX, landed.minY, landed.minZ, landed.maxX, landed.maxY, landed.maxZ))
        assertTrue(corrected.length() < 0.02)
        every { level.noCollision(player, any()) } returns false
        assertSame(movement, adjust(previous))
        every { level.noCollision(player, any()) } returns true
        every { level.getBlockCollisions(player, any()) } returns emptyList()
        assertSame(movement, adjust(previous))
    }

    @Test fun `drag sweep stops at world walls while preserving movement along the wall`() {
        val level = mockk<Level>()
        every { level.worldBorder } returns WorldBorder()
        val floor = Shapes.create(AABB(-10.0, 0.0, -10.0, 10.0, 1.0, 10.0))
        val wall = Shapes.create(AABB(1.0, 1.0, -10.0, 2.0, 10.0, 10.0))
        every { level.getBlockCollisions(null, any()) } returns listOf(floor, wall)
        val box = AABB(0.2, 1.0, 0.2, 0.8, 2.8, 0.8)
        val result = MovementSubsteps.resolve(Vector3d(2.0, -0.08, 2.0)) { step, offset ->
            Entity.collideBoundingBox(null, step.toMinecraft(), box.move(offset.toMinecraft()), level, emptyList()).toJOML()
        }
        assertEquals(0.2, result.x, 1e-10)
        assertEquals(0.0, result.y, 1e-10)
        assertEquals(2.0, result.z, 1e-10)
    }

    @Test fun `upward dragging cannot carry the entity through a world ceiling`() {
        val level = mockk<Level>()
        every { level.worldBorder } returns WorldBorder()
        val ceiling = Shapes.create(AABB(-10.0, 3.0, -10.0, 10.0, 4.0, 10.0))
        every { level.getBlockCollisions(null, any()) } returns listOf(ceiling)
        val box = AABB(0.2, 1.0, 0.2, 0.8, 2.8, 0.8)
        val result = MovementSubsteps.resolve(Vector3d(0.0, 2.0, 0.0)) { step, offset ->
            Entity.collideBoundingBox(null, step.toMinecraft(), box.move(offset.toMinecraft()), level, emptyList()).toJOML()
        }
        assertEquals(0.2, result.y, 1e-10)
    }
}
