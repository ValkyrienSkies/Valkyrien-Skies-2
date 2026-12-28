package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.VsBeta
import org.valkyrienskies.core.api.VsCoreApi
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.util.BugFixUtil

/**
 * Damage to living entities from ship hulls: a strike hurts as falling at the speed at which hull and entity close on
 * each other would, and a landing on a ship is measured against the ship's own motion. 
 */
object ShipCollisionDamage {
    // Ticks an entity must stay clear of a ship before that ship can strike it again
    private const val SEPARATION_TICKS = 10
    // Ticks without strikes after a correction, and after a teleport, which the client confirms later
    private const val SETTLE_TICKS = 2
    private const val TELEPORT_TICKS = 20
    private const val FALL_MOVES = 3
    private val WALKABLE_NORMAL_Y = Math.sin(Math.toRadians(45.0))
    private const val GRAVITY = 0.08
    private const val DRAG = 0.98

    private val config get() = VSGameConfig.SERVER.ShipCollisionDamage

    class State {
        internal var struckBy: ShipId? = null
        internal var struckTick = 0L
        internal var noStrikeUntil = 0L
        private var placed = false
        private var x = 0.0
        private var y = 0.0
        private var z = 0.0
        private var frame: ShipId? = null
        private var tick = Long.MIN_VALUE / 2
        private var moved = false
        private var vx = 0.0
        private var vy = 0.0
        private var vz = 0.0
        private var fall = 0.0
        private var fallAge = FALL_MOVES + 1

        fun accept(position: Vec3, now: Long, frame: ShipId?) {
            // A move into another frame is offset by the client's ship lag; bunched packets cover a client tick each
            moved = placed && frame == this.frame
            if (moved) {
                val ticks = maxOf(1L, now - tick).toDouble()
                vx = (position.x - x) / ticks
                vy = (position.y - y) / ticks
                vz = (position.z - z) / ticks
                if (vy < fall || ++fallAge > FALL_MOVES) {
                    fall = vy
                    fallAge = 0
                }
            }
            this.frame = frame
            x = position.x
            y = position.y
            z = position.z
            tick = now
            placed = true
        }

        fun settle(until: Long, teleported: Boolean) {
            placed = false
            moved = false
            noStrikeUntil = until
            if (teleported) fallAge = FALL_MOVES + 1
        }

        internal fun velocity(now: Long): Vector3d? = if (moved && now - tick <= 1) Vector3d(vx, vy, vz) else null

        internal fun land(): Double? = if (fallAge <= FALL_MOVES) fall.also { fallAge = FALL_MOVES + 1 } else null
    }

    private class Hit(val speed: Double, val block: BlockPos, val landing: Boolean)

    private val hits = HashMap<LivingEntity, Hit>()
    private val teleported = HashSet<ShipId>()

    private var striking = false

    @JvmStatic
    fun strikes(entity: Entity) = striking && !entity.level().isClientSide

    @OptIn(VsBeta::class)
    fun init(core: VsCoreApi) {
        core.afterShipTeleportEvent.on { event -> teleported.addAll(event.ships) }
    }

    @JvmStatic
    fun settle(entity: Entity, teleport: Boolean) {
        (entity as IEntityDraggingInformationProvider).draggingInformation.strikes
            .settle(entity.level().gameTime + if (teleport) TELEPORT_TICKS else SETTLE_TICKS, teleport)
    }

    /** The share of a part's velocity its step this tick shows; 0 for a teleport or a portal's jump. */
    fun pace(ship: Ship, piece: ShipPhysicalPiece?, shift: Double, turn: Double, centre: Vector3dc, reach: Double): Double {
        if (teleported.contains(ship.id)) return 0.0
        val speed = EntityDragger.hullVelocity(ship, piece, centre).length()
        val spin = ship.angularVelocity.length() / 20.0
        if (piece != null && (shift > 4.0 * speed + 0.25 || turn > 4.0 * spin + 0.05)) return 0.0
        val moving = speed + spin * reach
        return if (moving > 0.0) minOf(1.0, (shift + turn * reach) / moving) else 1.0
    }

    /** Whether [entity] met [ship] within [SEPARATION_TICKS]; a [touching] entity's meeting goes on. */
    fun meet(entity: Entity, ship: Ship, touching: Boolean): Boolean {
        val state = (entity as IEntityDraggingInformationProvider).draggingInformation.strikes
        val now = entity.level().gameTime
        val met = state.struckBy == ship.id && now - state.struckTick < SEPARATION_TICKS
        if (touching) {
            state.struckBy = ship.id
            state.struckTick = now
        }
        return met
    }

    /** Records the strike of a hull moving at [hull] at [point], less a [carrier]'s motion, on [entity]. */
    fun contact(entity: Entity, ship: Ship, worldToShip: Matrix4dc, fresh: Boolean, normal: Vector3dc, hull: Vector3dc,
        carrier: Vector3dc?, point: Vector3dc, pace: Double) {
        if (entity !is LivingEntity) return
        val now = entity.level().gameTime
        val state = (entity as IEntityDraggingInformationProvider).draggingInformation.strikes
        // A hull passing through within the tick leaves no overlap
        state.struckBy = ship.id
        state.struckTick = now
        if (!fresh || now < state.noStrikeUntil) return
        // A client's moves are in the world; a late player is at rest on its carrier
        val own = state.velocity(now)?.apply { carrier?.let { sub(it) } } ?: if (entity is ServerPlayer) Vector3d()
            else Vector3d(entity.deltaMovement.x, entity.deltaMovement.y, entity.deltaMovement.z)
        val speed = Vector3d(hull).mul(pace).sub(own).dot(normal)
        if (speed <= 0.0) return
        // A deck rising into the entity is a landing, not a strike
        val landing = normal.y() >= WALKABLE_NORMAL_Y
        if (!landing && !config.enabled) return
        val block = struckBlock(entity, ship, entity.boundingBox, worldToShip, point) ?: return
        if ((hits[entity]?.speed ?: 0.0) < speed) hits[entity] = Hit(speed, block, landing)
    }

    /** A client's report that [ship] carries [entity]: a deck under it rose into it, a landing. */
    fun carried(entity: Entity, ship: Ship, piece: ShipPhysicalPiece?) {
        if (entity !is LivingEntity) return
        val feet = entity.boundingBox.let { AABB(it.minX, it.minY - 0.05, it.minZ, it.maxX, it.minY, it.maxZ) }
        val point = Vector3d(entity.x, entity.y, entity.z)
        val block = struckBlock(entity, ship, feet, piece?.worldToShip ?: ship.worldToShip, point) ?: return
        val fall = (entity as IEntityDraggingInformationProvider).draggingInformation.strikes.land() ?: return
        val speed = EntityDragger.hullVelocity(ship, piece, point).y - fall
        if (speed > 0.0 && (hits[entity]?.speed ?: 0.0) < speed) hits[entity] = Hit(speed, block, true)
    }

    private fun struckBlock(entity: Entity, ship: Ship, box: AABB, worldToShip: Matrix4dc, point: Vector3dc): BlockPos? {
        val touching = box.inflate(EntityDragger.TOUCH_MARGIN).toJOML().transform(worldToShip)
        val local = BugFixUtil.shipCollisionBounds(touching, ship.shipAABB) ?: return null
        val at = worldToShip.transformPosition(point, Vector3d())
        var nearest: BlockPos? = null
        var nearestDistance = Double.POSITIVE_INFINITY
        for (pos in BlockPos.betweenClosed(Mth.floor(local.minX), Mth.floor(local.minY), Mth.floor(local.minZ),
            Mth.floor(local.maxX), Mth.floor(local.maxY), Mth.floor(local.maxZ))) {
            val distance = at.distanceSquared(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
            if (distance >= nearestDistance || entity.level().getBlockState(pos).isAir) continue
            nearest = pos.immutable()
            nearestDistance = distance
        }
        return nearest
    }

    /** Hurts each entity struck this tick by its hardest strike, through the struck block's fall rule. */
    fun strike(level: Level) {
        teleported.removeIf { id -> level.shipObjectWorld.allShips.getById(id).let { it == null || it.chunkClaimDimension == level.dimensionId } }
        if (hits.isEmpty()) return
        hits.keys.removeIf { it.isRemoved }
        val struck = hits.entries.filter { it.key.level() === level }.map { it.toPair() }
        struck.forEach { hits.remove(it.first) }
        for ((entity, hit) in struck) {
            if (!entity.isAlive) continue
            val state = level.getBlockState(hit.block)
            striking = !hit.landing
            try {
                state.block.fallOn(level, state, hit.block, entity, fallFor(hit.speed).toFloat())
            } finally {
                striking = false
            }
            // As vanilla resets a fall it has hurt for
            if (hit.landing) {
                entity.resetFallDistance()
                (entity as IEntityDraggingInformationProvider).draggingInformation.strikes.land()
            }
        }
    }

    @JvmStatic
    fun damage(amount: Float) = amount * config.damageScale.toFloat()

    /** Sets the fall of [entity] landing on a ship to the fall whose landing speed is its closing speed. */
    @JvmStatic
    fun land(entity: Entity, pos: BlockPos) {
        if (entity.fallDistance <= 0f || entity.level().isClientSide) return
        val ship = entity.level().getShipManagingPos(pos) ?: return
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        val piece = entity.level().allShips.getSplitPieces(ship.id).minByOrNull {
            it.shipToWorld.transformPosition(Vector3d(pos.x + 0.5, pos.y + 1.0, pos.z + 0.5)).distanceSquared(entity.x, entity.y, entity.z)
        }
        val point = (piece?.shipToWorld ?: ship.shipToWorld).transformPosition(Vector3d(pos.x + 0.5, pos.y + 1.0, pos.z + 0.5))
        val own = info.strikes.land()
            ?: (entity.deltaMovement.y + if (info.isEntityBeingDraggedByAShip()) info.addedMovementLastTick.y() else 0.0)
        val speed = EntityDragger.hullVelocity(ship, piece, point).y - own
        entity.fallDistance = fallFor(speed).toFloat()
    }

    /** The height a living entity falls from rest to land at [speed] blocks per tick, under vanilla's gravity and drag. */
    private fun fallFor(speed: Double): Double {
        var fallen = 0.0
        var velocity = 0.0
        while (velocity < speed) {
            val next = (velocity + GRAVITY) * DRAG
            // Past vanilla's terminal speed, as a fall without drag
            if (next - velocity < 1.0E-4) return fallen + (speed * speed - velocity * velocity) / (2.0 * GRAVITY)
            // Between two ticks' speeds, the fall between their heights
            if (next >= speed) return fallen + velocity * (speed - velocity) / (next - velocity)
            fallen += velocity
            velocity = next
        }
        return fallen
    }
}
