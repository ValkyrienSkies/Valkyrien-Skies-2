package org.valkyrienskies.mod.compat.swinging_lanterns

import dev.rilith.swinginglanterns.physics.LanternFrameTransform
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.properties.ShipTransform

class VSPoseTransform(val transform: ShipTransform): LanternFrameTransform {
    override fun localPointToWorld(p0: Double, p1: Double, p2: Double): DoubleArray {
        val localPoint = Vector3d(p0, p1, p2)
        transform.shipToWorld.transformPosition(localPoint)
        return doubleArrayOf(localPoint.x, localPoint.y, localPoint.z)
    }

    override fun worldDirectionToLocal(p0: Double, p1: Double, p2: Double): DoubleArray {
        val worldDirection = Vector3d(p0, p1, p2)
        transform.worldToShip.transformDirection(worldDirection)
        return doubleArrayOf(worldDirection.x, worldDirection.y, worldDirection.z)
    }

    override fun localDirectionToWorld(p0: Double, p1: Double, p2: Double): DoubleArray {
        val localDirection = Vector3d(p0, p1, p2)
        transform.shipToWorld.transformDirection(localDirection)
        return doubleArrayOf(localDirection.x, localDirection.y, localDirection.z)
    }
}
