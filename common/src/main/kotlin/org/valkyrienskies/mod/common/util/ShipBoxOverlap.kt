package org.valkyrienskies.mod.common.util

import net.minecraft.world.phys.AABB
import org.joml.Intersectiond
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.Ship

/** Finds which boxes in [ship] the world box [box] overlaps. */
class ShipBoxOverlap(private val ship: Ship, box: AABB) {
    private val center = box.center.toJOML()
    private val half = Vector3d(box.xsize, box.ysize, box.zsize).mul(0.5)
    private val shipX = ship.shipToWorld.transformDirection(Vector3d(X))
    private val shipY = ship.shipToWorld.transformDirection(Vector3d(Y))
    private val shipZ = ship.shipToWorld.transformDirection(Vector3d(Z))
    private val scale = Vector3d(shipX.length(), shipY.length(), shipZ.length())
    private val shipCenter = Vector3d()
    private val shipHalf = Vector3d()

    init {
        shipX.normalize()
        shipY.normalize()
        shipZ.normalize()
    }

    fun overlaps(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double): Boolean {
        ship.shipToWorld.transformPosition(shipCenter.set(minX + maxX, minY + maxY, minZ + maxZ).mul(0.5))
        shipHalf.set(maxX - minX, maxY - minY, maxZ - minZ).mul(scale).mul(0.5)
        return Intersectiond.testObOb(center, X, Y, Z, half, shipCenter, shipX, shipY, shipZ, shipHalf)
    }

    private companion object {
        val X = Vector3d(1.0, 0.0, 0.0)
        val Y = Vector3d(0.0, 1.0, 0.0)
        val Z = Vector3d(0.0, 0.0, 1.0)
    }
}
