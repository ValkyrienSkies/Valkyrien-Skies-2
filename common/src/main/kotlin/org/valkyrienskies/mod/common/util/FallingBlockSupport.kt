package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.BrushableBlock
import net.minecraft.world.level.block.FallingBlock
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import kotlin.math.abs

object FallingBlockSupport {
    private const val COS2_45 = 0.5 - 1e-9
    private const val LANDING_LIFT = 0.01
    private const val SHIP_PROBE_DEPTH = 0.1
    // Entity.getBlockPosBelowThatAffectsMyMovement
    private const val FRICTION_PROBE_DEPTH = 0.500001
    // ParticleUtils.spawnParticleBelow
    private const val DUST_DROP = 0.05

    fun fallsOnShip(block: Block): Boolean = block is FallingBlock || block is BrushableBlock

    fun isFreeOnShip(level: Level, pos: BlockPos): Boolean? =
        level.getShipManagingPos(pos)?.let { !isHeld(level, it, pos) }

    // Each axis's part of world down is carried by the neighbour it points to if that neighbour is solid
    private fun isHeld(level: Level, ship: Ship, pos: BlockPos): Boolean {
        val down = shipDown(ship)
        var carried = 0.0
        for (axis in Direction.Axis.values()) {
            val part = down[axis.ordinal]
            if (part == 0.0) continue
            val side = Direction.get(if (part > 0) Direction.AxisDirection.POSITIVE else Direction.AxisDirection.NEGATIVE, axis)
            if (!FallingBlock.isFree(level.getBlockState(pos.relative(side)))) carried += part * part
            if (carried >= COS2_45) return true
        }
        return false
    }

    // The bottom of a ship cell may not face down
    fun startFromCellCentre(level: Level, pos: BlockPos, entity: Entity) {
        val ship = level.getShipManagingPos(pos) ?: return
        val start = ship.worldToShip.transformDirection(Vector3d(0.0, -entity.bbHeight / 2.0, 0.0)).add(pos.center.toJOML())
        entity.setPos(start.x, start.y, start.z)
    }

    fun landingShip(entity: FallingBlockEntity): Ship? {
        val level = entity.level()
        val probe = entity.boundingBox.expandTowards(0.0, -SHIP_PROBE_DEPTH, 0.0).toJOML()
        var under: Ship? = null
        for (ship in level.shipObjectWorld.loadedShips.getIntersecting(probe, level.dimensionId)) {
            if (isHeld(level, ship, landingCell(entity, ship))) return ship
            if (under == null) under = ship
        }
        // Vanilla drops the block as an item on a ship that cannot hold it.
        return under?.takeIf { !onWorld(entity) }
    }

    private fun onWorld(entity: Entity): Boolean =
        !entity.level().noCollision(entity, entity.boundingBox.move(0.0, -LANDING_LIFT, 0.0))

    fun landingCell(entity: Entity, ship: Ship): BlockPos = shipCell(entity, ship, LANDING_LIFT)

    fun landed(entity: FallingBlockEntity): Boolean {
        val ship = landingShip(entity) ?: return onWorld(entity)
        // VS2's dragging already carries an entity standing on a ship so its own motion is relative to the ship
        val drag = (entity as IEntityDraggingInformationProvider).draggingInformation
        val dragged = drag.isEntityBeingDraggedByAShip() && drag.lastShipStoodOn == ship.id
        val shipMotion = if (dragged) Vector3d() else Vector3d(ship.velocity)
            .add(ship.angularVelocity.cross(entity.position().toJOML().sub(ship.transform.positionInWorld), Vector3d())).mul(0.05)
        val relative = entity.deltaMovement.toJOML().sub(shipMotion)
        val still = LivingEntity.MIN_MOVEMENT_DISTANCE
        if (abs(relative.x) < still && abs(relative.y) < still && abs(relative.z) < still) return true
        // Only a ship that holds the block applies friction
        if (!isHeld(entity.level(), ship, landingCell(entity, ship))) return false
        val friction = entity.level().getBlockState(shipCell(entity, ship, -FRICTION_PROBE_DEPTH)).block.friction * 0.98
        entity.setDeltaMovement(shipMotion.x + relative.x * friction, shipMotion.y + relative.y, shipMotion.z + relative.z * friction)
        return false
    }

    fun dustPoint(level: Level, pos: BlockPos, random: RandomSource): Vector3d? {
        val ship = level.getShipManagingPos(pos) ?: return null
        val down = shipDown(ship)
        val point = Vector3d(random.nextDouble(), random.nextDouble(), random.nextDouble())
        var toFace = Double.MAX_VALUE
        for (i in 0..2) {
            if (down[i] > 0) toFace = minOf(toFace, (1 - point[i]) / down[i])
            if (down[i] < 0) toFace = minOf(toFace, -point[i] / down[i])
        }
        return point.fma(toFace + DUST_DROP, down).add(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
    }

    private fun shipCell(entity: Entity, ship: Ship, lift: Double): BlockPos {
        val point = ship.worldToShip.transformPosition(Vector3d(entity.x, entity.y + lift, entity.z))
        return BlockPos.containing(point.x, point.y, point.z)
    }

    private fun shipDown(ship: Ship): Vector3d =
        ship.worldToShip.transformDirection(Vector3d(0.0, -1.0, 0.0)).normalize()
}
