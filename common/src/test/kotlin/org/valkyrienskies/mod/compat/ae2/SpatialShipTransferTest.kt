package org.valkyrienskies.mod.compat.ae2

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import org.joml.Matrix4d
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpatialShipTransferTest {
    private val region = AABB(0.0, 0.0, 0.0, 5.0, 5.0, 5.0)

    @Test
    fun outsideFaceMayTouchButMayNotStraddleBoundary() {
        val outside = SpatialHull(region, Matrix4d())
        outside.add(BlockPos(5, 0, 0)) { _, _ -> error("Not in region") }
        assertFalse(outside.inside)
        val crossing = SpatialHull(region, Matrix4d().translate(-0.12, 0.0, 0.0))
        crossing.add(BlockPos.ZERO) { _, _ -> false }
        assertTrue(crossing.crossesBoundary)
    }

    @Test
    fun separatedPartsOnTheSameShipMustBothFit() {
        for (order in listOf(listOf(-5, 1), listOf(1, -5))) {
            val ship = SpatialHull(region, Matrix4d().scale(0.75))
            order.forEach { x -> ship.add(BlockPos(x, 1, 1)) { _, _ -> false } }
            assertTrue(ship.crossesBoundary)
        }
    }

    @Test
    fun rotationAndScaleSeparateEmptyCornersFromBlockedSpace() {
        val transform = Matrix4d().translate(2.0, 1.0, 2.0).rotateY(Math.PI / 4).scale(1.5)
        val ship = SpatialHull(region, transform)
        ship.add(BlockPos.ZERO) { _, overlaps ->
            assertFalse(overlaps(AABB(2.0, 1.0, 2.8, 2.2, 2.0, 3.0)))
            assertFalse(overlaps(AABB(2.0, 0.0, 1.0, 4.0, 1.0, 3.0)))
            overlaps(AABB(2.9, 1.0, 1.9, 3.1, 1.5, 2.1))
        }
        assertTrue(ship.inside)
        assertTrue(ship.obstructed)
        assertFalse(ship.crossesBoundary)
    }

    @Test
    fun tiltedBlockOutsideWithOverlappingBoundsDoesNotCancel() {
        val transform = Matrix4d().translate(-1.15, 1.0, -0.55).rotateY(Math.PI / 4)
        val ship = SpatialHull(region, transform)
        ship.add(BlockPos.ZERO) { _, _ -> false }
        assertFalse(ship.inside)
        assertFalse(ship.crossesBoundary)
    }
}
