package org.valkyrienskies.mod.common.util

import net.minecraft.world.phys.AABB
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.primitives.Intersectiond
import org.valkyrienskies.mod.common.transformAabbToObb

internal class PistonSweep(box: AABB, transform: Matrix4dc) {
    private val center = Vector3d()
    private val x = Vector3d()
    private val y = Vector3d()
    private val z = Vector3d()
    private val half = Vector3d()
    private val shapeCenter = Vector3d()
    private val shapeHalf = Vector3d()

    init {
        transformAabbToObb(box.toJOML(), transform, center, x, y, z, half)
    }

    fun intersects(box: AABB) = intersects(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)

    fun intersects(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): Boolean {
        shapeCenter.set(x0 + x1, y0 + y1, z0 + z1).mul(0.5)
        shapeHalf.set(x1 - x0, y1 - y0, z1 - z0).mul(0.5)
        return Intersectiond.testObOb(center, x, y, z, half, shapeCenter, AXIS_X, AXIS_Y, AXIS_Z, shapeHalf)
    }

    private companion object {
        val AXIS_X = Vector3d(1.0, 0.0, 0.0)
        val AXIS_Y = Vector3d(0.0, 1.0, 0.0)
        val AXIS_Z = Vector3d(0.0, 0.0, 1.0)
    }
}
