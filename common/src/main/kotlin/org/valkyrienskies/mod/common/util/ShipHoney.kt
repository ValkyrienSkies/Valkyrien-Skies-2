package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.CompatUtil
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.util.ShipCollisionQuery.MIN_WALKABLE_NORMAL_Y
import kotlin.math.abs

/** Finds which faces of honey on ships entities slide down. Is this overkill? Yes. However, :sparkles: parity :sparkles: */
object ShipHoney {
    /**
     * In vanilla, honey considers you sliding if you are below its top face.
     * slidingY is the y to compare with the top of the honey at [pos].
     * On ships, it is below the top for every [entity] that is not above a face it could stand on.
     */
    fun slidingY(y: Double, pos: BlockPos, entity: Entity): Double {
        val ship = entity.level().getShipManagingPos(pos) ?: return y
        val up = upIn(ship)
        val floor = Vec3.atLowerCornerOf(Direction.getNearest(up.x(), up.y(), up.z()).normal)
        if (up.dot(floor.x, floor.y, floor.z) < MIN_WALKABLE_NORMAL_Y) return pos.y.toDouble()
        val fromCenter = CompatUtil.toSameSpaceAs(entity.level(), entity.position(), ship)
            .subtract(Vec3.atCenterOf(pos))
        return pos.y + 0.5 + fromCenter.dot(floor)
    }

    /** Whether the bottom of the honey at [pos] is a wall. */
    fun isBottomWall(level: Level, pos: BlockPos): Boolean {
        val ship = level.getShipManagingPos(pos) ?: return false
        return abs(upIn(ship).y()) < MIN_WALKABLE_NORMAL_Y
    }

    private fun upIn(ship: Ship): Vector3dc =
        ship.worldToShip.transformDirection(Vector3d(0.0, 1.0, 0.0)).normalize()
}
