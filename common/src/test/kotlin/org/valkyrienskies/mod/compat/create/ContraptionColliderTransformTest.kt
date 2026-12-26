package org.valkyrienskies.mod.compat.create

import io.mockk.every
import io.mockk.mockk
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4d
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.Vector3i
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.Ship

class ContraptionColliderTransformTest {
    @Test
    fun collisionUsesOneDisplacementQueryInTheEntityFrame() {
        val matrix = Matrix4d().translation(28_000_000.0, 100.0, -27_000_000.0).rotateY(Math.PI / 2).scale(2.0)
        val ship = mockk<Ship>()
        every { ship.shipToWorld } returns matrix
        every { ship.worldToShip } returns matrix.invert(Matrix4d())
        val local = Vec3(0.25, 0.0, 0.0)
        val world = Vec3(0.0, 0.0, -0.5)
        var calls = 0
        for ((source, destination) in listOf(ship to null, null to ship, ship to ship, null to null)) {
            val requested = if (source == null) world else local
            val expected = if (destination == null) world else local
            val result = ContraptionColliderTransform.collide(requested, source, destination) { movement ->
                calls++
                assertEquals(0.0, movement.distanceTo(expected), 1e-10)
                movement.scale(0.5)
            }
            assertEquals(0.0, result.distanceTo(requested.scale(0.5)), 1e-10)
        }
        assertEquals(4, calls)
    }

    @Test
    fun walkableContactPreservesHorizontalMotionAndResolvesTheSamePenetration() {
        for (angle in listOf(-45.0, -16.0, 0.0, 16.0, 45.0)) {
            val normal = Vec3(0.0, 1.0, 0.0).zRot(Math.toRadians(angle).toFloat())
            val correction = normal.scale(0.08 * normal.y)
            val response = ContraptionColliderTransform.playerResponse(correction)
            assertEquals(0.0, response.horizontalDistanceSqr())
            assertEquals(correction.dot(normal), response.dot(normal), 1e-9)
            assertEquals(0.08, response.y, 1e-5)
        }
    }

    @Test
    fun translatingPlatformsCarryPlayersAlongShipUpWithoutApplyingTheLiftTwice() {
        val ship = mockk<Ship>()
        for (angle in listOf(-45.0, -16.0, 0.0, 16.0, 45.0)) {
            val toWorld = Matrix4d().rotateY(0.7).rotateZ(Math.toRadians(angle)).scale(0.8)
            every { ship.worldToShip } returns toWorld.invert(Matrix4d())
            for (rise in listOf(-0.49, 0.0, 0.25)) {
                val travel = Vec3(0.03, rise, -0.02)
                val carry = ContraptionColliderTransform.playerPlatformMotion(travel, ship)
                assertEquals(0.0, carry.y)
                val lift = toWorld.transformDirection(Vector3d(0.0, rise, 0.0))
                val height = if (rise == 0.0) 0.0 else lift.lengthSquared() / lift.y
                val actual = toWorld.transformDirection(Vector3d(carry.x, 0.0, carry.z)).add(0.0, height, 0.0)
                val expected = toWorld.transformDirection(Vector3d(travel.x, travel.y, travel.z))
                assertEquals(0.0, actual.distance(expected), 1e-9)
            }
        }
    }

    @Test
    fun wallsCeilingsAndSteepContactKeepTheirResponse() {
        for (motion in listOf(Vec3.ZERO, Vec3(0.0, -0.1, 0.0), Vec3(0.1, 0.0, 0.0), Vec3(0.1, 0.08, 0.0))) {
            assertEquals(motion, ContraptionColliderTransform.playerResponse(motion))
        }
    }

    @Test
    fun impossibleMotionNeverStartsAnUnboundedCollisionSweep() {
        for (length in listOf(28_000_000.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val movement = Vec3(length, 0.0, 0.0)
            assertEquals(Vec3.ZERO, ContraptionColliderTransform.collide(movement, null, null) { error("queried") })
        }
    }

    @Test
    fun voxelCentersMatchCreateForRotatedAndScaledParents() {
        val anchor = Vector3d(12.0, -3.0, 5.0)
        val center = Vector3d(0.5)
        for (axis in listOf(Vector3d(1.0, 0.0, 0.0), Vector3d(0.0, 1.0, 0.0), Vector3d(0.0, 0.0, 1.0))) {
            for (angle in listOf(0.0, Math.PI / 2, Math.PI, 0.37)) {
                for (scale in listOf(0.5, 1.0, 2.0)) {
                    val rotation = Quaterniond().rotationAxis(angle, axis.x, axis.y, axis.z)
                    val parentRotation = Quaterniond().rotateXYZ(0.2, -0.4, 0.7)
                    for (index in listOf(Vector3d(), Vector3d(4.0, -2.0, 3.0))) {
                        // Create: anchor + c + R(localCorner + c - c).
                        val expected = rotation.transform(Vector3d(index)).add(center).add(anchor)
                        // Native: pivot + R(index + managerOffset + childOffset).
                        val actual = rotation.transform(Vector3d(index).add(center).add(ContraptionColliderTransform.voxelOffset()))
                            .add(ContraptionColliderTransform.pivot(anchor))
                        parentRotation.transform(expected.mul(scale))
                        parentRotation.transform(actual.mul(scale))
                        assertEquals(0.0, expected.distance(actual), 1e-10)
                    }
                }
            }
        }
    }

    @Test
    fun debugBoxUsesFullVoxelBounds() {
        assertEquals(Vector3d(5.0, 3.0, 7.0), ContraptionColliderTransform.boxLengths(Vector3i(-2, 0, -3), Vector3i(2, 2, 3)))
    }
}
