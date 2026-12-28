package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelReader
import net.minecraft.world.phys.AABB
import org.joml.primitives.AABBd
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.getShipsIntersecting

// Vanilla Level.noCollision reads world chunks only — ship blocks at the same world AABB live in shipyard chunks and aren't seen. Wrap projects the input AABB through each intersecting ship's worldToShip and re-runs noCollision in shipyard space; non-empty in either frame returns false.
object ShipAwareCollisionUtil {

    private val VS_SCRATCH: ThreadLocal<AABBd> = ThreadLocal.withInitial { AABBd() }

    @JvmStatic
    fun noCollisionIncludingShips(level: Level, entity: Entity?, worldAabb: AABB): Boolean {
        if (!level.noCollision(entity, worldAabb)) return false
        val worldAabbJoml = worldAabb.toJOML()
        for (ship in level.getShipsIntersecting(worldAabbJoml)) {
            val shipLocalJoml = VS_SCRATCH.get().set(worldAabbJoml).transform(ship.transform.worldToShip)
            if (!level.noCollision(entity, shipLocalJoml.toMinecraft())) return false
        }
        return true
    }

    @JvmStatic
    fun noCollisionIncludingShips(level: Level, worldAabb: AABB): Boolean {
        if (!level.noCollision(worldAabb)) return false
        val worldAabbJoml = worldAabb.toJOML()
        for (ship in level.getShipsIntersecting(worldAabbJoml)) {
            val shipLocalJoml = VS_SCRATCH.get().set(worldAabbJoml).transform(ship.transform.worldToShip)
            if (!level.noCollision(shipLocalJoml.toMinecraft())) return false
        }
        return true
    }

    // Ships only — leaves the world-block check to the caller so vanilla's own rules for world terrain are unchanged.
    @JvmStatic
    fun noShipCollision(level: Level, worldAabb: AABB): Boolean {
        val worldAabbJoml = worldAabb.toJOML()
        for (ship in level.getShipsIntersecting(worldAabbJoml)) {
            val shipLocalJoml = VS_SCRATCH.get().set(worldAabbJoml).transform(ship.transform.worldToShip)
            if (!level.noCollision(shipLocalJoml.toMinecraft())) return false
        }
        return true
    }

    // Whether an entity of this type standing at the bottom-center of pos would be clear of every ship's blocks.
    // Readers that aren't a full Level (e.g. WorldGenRegion during chunk generation) can't see ships, so they pass.
    @JvmStatic
    fun isSpawnPosClearOfShips(level: LevelReader, pos: BlockPos, type: EntityType<*>): Boolean {
        if (level !is Level || level.allShips.isEmpty()) return true
        return noShipCollision(level, type.getAABB(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5))
    }
}
