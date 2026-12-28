package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.isBlockInShipyard

internal object PistonEntityPush {
    private data class Push(val entity: Entity, val shipToWorld: Matrix4dc)
    private val active = ThreadLocal<Push>()

    @JvmStatic
    fun source(entity: Entity, pos: BlockPos): Ship? {
        val level = entity.level()
        val ship = level.getShipManagingPos(pos) ?: return null
        return if (level.isBlockInShipyard(entity.blockPosition())) null else ship
    }

    @JvmStatic
    fun candidates(level: Level, pos: BlockPos, bounds: AABB, entities: List<Entity>): List<Entity> {
        if (entities.isEmpty()) return entities
        val ship = level.getShipManagingPos(pos) ?: return entities
        val sweep = PistonSweep(bounds, ship.shipToWorld)
        return entities.filter {
            if (level.isBlockInShipyard(it.blockPosition())) bounds.intersects(it.boundingBox)
            else sweep.intersects(it.boundingBox)
        }
    }

    @JvmStatic
    fun localBounds(entity: Entity, pos: BlockPos, bounds: AABB): AABB {
        val ship = source(entity, pos) ?: return bounds
        return bounds.toJOML().transform(ship.worldToShip).toMinecraft()
    }

    @JvmStatic
    fun slimeVelocity(ship: Ship, direction: Direction, velocity: Vec3): Vec3 {
        val step = direction.normal
        val axis = ship.shipToWorld.transformDirection(
            step.x.toDouble(), step.y.toDouble(), step.z.toDouble(), Vector3d()
        ).normalize().toMinecraft()
        return velocity.add(axis.scale(1.0 - velocity.dot(axis)))
    }

    @JvmStatic
    fun withShip(entity: Entity, ship: Ship, move: Runnable) {
        val previous = active.get()
        active.set(Push(entity, ship.shipToWorld))
        try {
            move.run()
        } finally {
            if (previous == null) active.remove() else active.set(previous)
        }
    }

    @JvmStatic
    fun worldMovement(entity: Entity, movement: Vec3): Vec3 {
        val push = active.get() ?: return movement
        if (push.entity !== entity || movement == Vec3.ZERO) return movement
        return push.shipToWorld.transformDirection(movement.toJOML()).toMinecraft()
    }
}
