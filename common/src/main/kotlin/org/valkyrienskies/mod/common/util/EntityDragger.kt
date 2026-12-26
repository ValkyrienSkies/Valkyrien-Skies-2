package org.valkyrienskies.mod.common.util

import net.minecraft.server.level.ServerPlayer
import net.minecraft.core.BlockPos
import org.valkyrienskies.mod.client.ClientBlockStateInfo
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.config.VSGameConfig
import net.minecraft.world.phys.AABB
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.Vec3
import org.joml.Quaterniond
import org.joml.Vector3d
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.joml.Vector3dc
import org.joml.primitives.AABBd
import org.valkyrienskies.core.util.toAABBd
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.api.toMinecraft
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.core.api.bodies.properties.BodyTransform
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.mod.util.BugFixUtil
import org.valkyrienskies.mod.mixinducks.server.ShipMovementListener
import java.util.function.Predicate
import org.joml.Matrix4d
import org.joml.Matrix4dc
import org.joml.primitives.AABBdc
import org.valkyrienskies.core.api.ships.properties.ShipId
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.cos

object EntityDragger {
    fun dragEntitiesWithShips(entities: Iterable<Entity>, preTick: Boolean = false) {
        for (entity in entities) {
            val info = (entity as? IEntityDraggingInformationProvider)?.draggingInformation ?: continue
            val lastSupport = info.sneakingSupport
            info.sneakingSupport = null
            info.presentedDragShip = null
            info.sweptContactTime = Double.NaN
            info.presentedPiece = null
            info.yawBeforeClientDrag = null
            info.mountedToEntity = entity.vehicle != null
            if (!isDraggable(entity)) continue
            val ship = info.lastShipStoodOn?.let { entity.level().shipObjectWorld.allShips.getById(it) }
            if (entity.isPassenger && ship is ClientShip && info.usesShipInterpolation && !entity.isControlledByLocalInstance &&
                org.valkyrienskies.mod.common.getShipMountedToData(entity, 1f)?.shipMountedTo?.id == ship.id) {
                EntityLerper.lerpLookStep(info, ship, entity)
            }
            if (entity.isPassenger && !entity.level().isBlockInShipyard(entity.blockPosition())) {
                org.valkyrienskies.mod.common.getShipMountedToData(entity, 1f)?.let { seat ->
                    WorldMountOffset.captureTree(entity)
                    val tickPos = seat.shipMountedTo.shipToWorld.transformPosition(seat.mountPosInShip, Vector3d())
                    entity.setPos(tickPos.x, tickPos.y, tickPos.z)
                    val heading = WorldMountOffset.seatHeading(entity, seat.shipMountedTo.transform.rotation,
                        WorldMountOffset.heading(entity, 1f), entity.yHeadRot, entity.xRot)
                    WorldMountOffset.placeTickTree(entity, 0f, seat.shipMountedTo.shipToWorld, heading)
                }
            }
            if (!info.isEntityBeingDraggedByAShip() && info.isSwept() && entity.vehicle == null &&
                (!entity.level().isClientSide || entity.isControlledByLocalInstance)) carrySwept(entity, info)
            if (ship != null && info.isEntityBeingDraggedByAShip() && entity.vehicle == null) {
                if (EntityShipCollisionUtils.isCollidingWithUnloadedShips(entity)) continue
                val oldHeading = WorldMountOffset.heading(entity, 1f)
                if (entity.isVehicle) WorldMountOffset.captureTree(entity)
                if (ship is ClientShip && info.usesShipInterpolation && !entity.isControlledByLocalInstance) {
                    EntityLerper.lerpStep(info, ship, entity)
                    info.presentedDragShip = ship.id
                    if (entity.isVehicle) WorldMountOffset.placeTickTree(entity, net.minecraft.util.Mth.wrapDegrees(WorldMountOffset.heading(entity, 1f) - oldHeading))
                    info.finishTick()
                    continue
                }
                val position = Vector3d(entity.x, entity.y, entity.z)
                val pieces = entity.level().allShips.getSplitPieces(ship.id)
                val contactAge = info.ticksSinceStoodOnShip
                val refreshSupport = if (pieces.isEmpty()) contactAge == EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES - 1 else contactAge > 0
                if (refreshSupport && entity.onGround() && !info.usesShipInterpolation) {
                    EntityShipCollisionUtils.recordSupportingShip(entity, ship.id)
                }
                val last = info.lastDragPiece ?: info.supportPiece
                val local = last?.worldToShip?.transformPosition(position, Vector3d())
                val piece = if (pieces.isEmpty()) null else {
                    val feet = entity.boundingBox.move(0.0, -0.01, 0.0).toJOML()
                    val nearby = pieces.filter { it.worldBounds.intersectsAABB(feet) }
                    val support = info.supportPiece
                    when {
                        support in nearby -> support
                        nearby.size == 1 -> nearby.first()
                        local != null -> nearby.ifEmpty { pieces }.minByOrNull {
                            it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(position)
                        }
                        else -> null
                    }
                }
                if (last != null && piece == null && local != null && info.lastPieces.isNotEmpty()) {
                    val target = ship.shipToWorld.transformPosition(local, Vector3d())
                    val survivor = info.lastPieces.minByOrNull { it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(target) }
                    if (survivor !== last) {
                        info.lastShipStoodOn = null
                        info.addedMovementLastTick = Vector3d()
                        info.addedYawRotLastTick = 0.0
                        info.finishTick()
                        continue
                    }
                }
                if (pieces.isNotEmpty() && piece == null) {
                    info.finishTick()
                    continue
                }
                val previous = if (piece != null && info.lastPieces.isNotEmpty()) {
                    val anchor = piece.worldToShip.transformPosition(position, Vector3d())
                    info.lastPieces.minBy { it.shipToWorld.transformPosition(anchor, Vector3d()).distanceSquared(position) }
                } else last ?: piece
                val previousToLocal = previous?.worldToShip ?: ship.prevTickTransform.worldToShip
                val currentToWorld = piece?.shipToWorld ?: ship.transform.shipToWorld
                info.supportPiece = piece
                info.lastDragPiece = piece
                info.lastPieces = pieces
                var movement: Vector3dc = ShipDraggingMath.movement(position, previousToLocal, currentToWorld)
                if (entity is Player && entity.isShiftKeyDown &&
                    (entity.onGround() || entity.fallDistance < entity.maxUpStep()) &&
                    !entity.abilities.flying && !entity.noPhysics && entity.deltaMovement.y <= 0.0 && movement.isFinite
                ) {
                    if (piece == null) info.sneakingSupport = ship.transform
                    movement = keepSneakingPlayerOnShip(entity, ship, movement, previous, piece, lastSupport)
                }
                if (movement.isFinite) {
                    val collision = if (entity.noPhysics) null else try {
                        info.dragStartTransform = previousToLocal
                        EntityShipCollisionUtils.adjustShipDraggingMovement(entity, ship.id, movement, piece)
                    } finally {
                        info.dragStartTransform = null
                    }
                    val clipped = collision?.movement ?: movement
                    entity.setPos(entity.x + clipped.x(), entity.y + clipped.y(), entity.z + clipped.z())
                    val controllingPlayer = (entity as? ServerPlayer) ?: (entity.controllingPassenger as? ServerPlayer)
                    (controllingPlayer?.connection as? ShipMovementListener)?.`vs$onShipDrag`(entity, clipped)
                    if (info.shouldImpulseMovement && entity.isControlledByLocalInstance) {
                        val acceleration = info.addedMovementLastTick.sub(movement, Vector3d())
                        entity.push(acceleration.x, acceleration.y, acceleration.z)
                    }
                    info.addedMovementLastTick = clipped
                    val yaw = ShipDraggingMath.draggedYaw(
                        previous?.shipToWorld?.getUnnormalizedRotation(Quaterniond()) ?: ship.prevTickTransform.shipToWorldRotation,
                        info.supportRotation(ship),
                        entity.yRot.toDouble()
                    )
                    if (ship is ClientShip) {
                        info.yawBeforeClientDrag = entity.yRot.toDouble()
                        if (piece != null) info.presentedPiece = EntityDraggingInformation.PieceDrag(previousToLocal, piece, entity.yRot.toDouble(), yaw)
                    }
                    entity.yRot += yaw.toFloat()
                    entity.yHeadRot += yaw.toFloat()
                    if (entity is LivingEntity) entity.yBodyRot += yaw.toFloat()
                    info.addedYawRotLastTick = yaw
                    info.presentedDragShip = ship.id
                    if (entity.isVehicle) WorldMountOffset.placeTickTree(entity, net.minecraft.util.Mth.wrapDegrees(WorldMountOffset.heading(entity, 1f) - oldHeading))
                    if (clipped.distanceSquared(movement) > 1e-12) {
                        entity.hasImpulse = true
                        if (collision?.landedOnWorld == true) {
                            info.lastShipStoodOn = null
                            info.addedMovementLastTick = Vector3d()
                        }
                    }
                }
            } else {
                if (entity.isControlledByLocalInstance && entity.vehicle == null && info.addedMovementLastTick.isFinite) {
                    val movement = info.addedMovementLastTick
                    if (movement.lengthSquared() > 1e-6) entity.push(movement.x(), movement.y(), movement.z())
                }
                info.addedMovementLastTick = Vector3d()
                info.addedYawRotLastTick = 0.0
                if (ship == null || info.ticksSinceStoodOnShip >= EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES) {
                    if (info.lastShipStoodOn != null) entity.hasImpulse = true
                    info.lastShipStoodOn = null
                }
            }
            info.finishTick()
        }
    }
    internal fun keepSneakingPlayerOnShip(player: Player, ship: Ship, movement: Vector3dc,
        oldPiece: ShipPhysicalPiece?, newPiece: ShipPhysicalPiece?, lastSupport: BodyTransform?): Vector3dc {
        var previous: BodyTransform = ship.prevTickTransform
        val current = ship.transform
        val stepHeight = player.maxUpStep().toDouble()
        fun sameFootprint(frame: BodyTransform) = frame.rotation == current.rotation && frame.scaling == current.scaling

        // Translation preserves the footprint exactly. Only changing orientation
        // or scale needs another support check after vanilla's movement check.
        if (oldPiece == null && newPiece == null && sameFootprint(previous)) {
            if (lastSupport == null || sameFootprint(lastSupport)) return movement
            val carry = ShipDraggingMath.movement(player.position().toJOML(), lastSupport.toModel, current.toWorld)
            if (!carry.isFinite || carry.distanceSquared(movement) > stepHeight * stepHeight) return movement
            previous = lastSupport
        }
        val box = player.boundingBox
        val oldBounds = box.inflate(0.0, 0.05, 0.0).expandTowards(0.0, -stepHeight, 0.0)
            .toJOML().transform(oldPiece?.worldToShip ?: previous.toModel)
        val nextBounds = box.move(movement.toMinecraft()).expandTowards(0.0, -stepHeight, 0.0)
            .toJOML().transform(newPiece?.worldToShip ?: current.worldToShip)
        val localBounds = BugFixUtil.shipCollisionBounds(
            AABBd(oldBounds).union(nextBounds).toMinecraft(), ship.shipAABB
        ) ?: return movement
        val support = ShipSneakingDrag(oldPiece?.shipToWorld ?: previous.toWorld, newPiece?.shipToWorld ?: current.shipToWorld)
        // One bounded shape scan on the carrying ship, shared by all fallback candidates.
        for (shape in player.level().getBlockCollisions(player, localBounds)) {
            if (oldPiece == null && newPiece == null) shape.forAllBoxes(support::addBox)
            else shape.forAllBoxes { x0,y0,z0,x1,y1,z1 ->
                val block = AABBd(x0,y0,z0,x1,y1,z1)
                val before = oldPiece ?: ShipPhysicalPiece.of(ship)
                val after = newPiece ?: ShipPhysicalPiece.of(ship)
                support.addClipped(ClippedShipBox.clip(block, before), ClippedShipBox.clip(block, after))
            }
        }
        val corrected = support.adjustDrag(box.toJOML(), movement, stepHeight)
        // Do not introduce a correction into stationary world blocks.
        return if (corrected === movement || player.level().noCollision(player, box.move(corrected.toMinecraft()))) {
            corrected
        } else {
            movement
        }
    }

    /**
     * Checks if the entity is a ServerPlayer and has a [serverRelativePlayerPosition] set. If it does, returns that, which is in ship space; otherwise, returns worldspace entity position.
     */
    fun Entity.serversidePosition(): Vec3 {
        if (this is IEntityDraggingInformationProvider && this.draggingInformation.isEntityBeingDraggedByAShip()) {
            if (this.draggingInformation.bestRelativeEntityPosition() != null) {
                return this.draggingInformation.bestRelativeEntityPosition()!!.toMinecraft()
            }
        }
        return this.position()
    }

    /**
     * Checks if the entity is a ServerPlayer and has a [serverRelativePlayerPosition] set. If it does, returns that, which is in ship space; otherwise, returns worldspace eye position.
     */
    fun Entity.serversideEyePosition(): Vec3 {
        if (this !is IEntityDraggingInformationProvider) return eyePosition
        val info = draggingInformation
        if (!info.isEntityBeingDraggedByAShip()) return eyePosition
        val feet = info.bestRelativeEntityPosition() ?: return eyePosition
        val ship = info.lastShipStoodOn?.let { level().allShips.getById(it) } ?: return eyePosition
        return info.worldToSupport(ship).transformDirection(0.0, eyeHeight.toDouble(), 0.0, Vector3d())
            .add(feet).toMinecraft()
    }

    /**
     * Checks if the entity is a ServerPlayer and has a [serverRelativePlayerYaw] set. If it does, returns that, which is in ship space; otherwise, returns worldspace eye rotation.
     */
    fun Entity.serversideEyeRotation(): Double {
        if (this is ServerPlayer && this is IEntityDraggingInformationProvider && this.draggingInformation.isEntityBeingDraggedByAShip()) {
            if (this.draggingInformation.serverRelativePlayerYaw != null) {
                return this.draggingInformation.serverRelativePlayerYaw!! * 180.0 / Math.PI
            }
        }
        return this.yRot.toDouble()
    }

    /**
     * Checks if the entity is a ServerPlayer and has a [serverRelativePlayerPosition] set. If it does, returns that, which is in ship space; otherwise, returns a default value.
     */
    fun Entity.serversideEyePositionOrDefault(default: Vec3): Vec3 {
        if (this is ServerPlayer && this is IEntityDraggingInformationProvider && this.draggingInformation.isEntityBeingDraggedByAShip()) {
            if (this.draggingInformation.serverRelativePlayerPosition != null) {
                return this.draggingInformation.serverRelativePlayerPosition!!.toMinecraft()
            }
        }
        return default
    }

    /**
     * Checks if the entity is a ServerPlayer and has a [serverRelativePlayerYaw] set. If it does, returns that, which is in ship space; otherwise, returns a default value.
     */
    fun Entity.serversideEyeRotationOrDefault(default: Double): Double {
        if (this is ServerPlayer && this is IEntityDraggingInformationProvider && this.draggingInformation.isEntityBeingDraggedByAShip()) {
            if (this.draggingInformation.serverRelativePlayerYaw != null) {
                return Math.toDegrees(this.draggingInformation.serverRelativePlayerYaw!!)
            }
        }
        return default
    }


    fun Entity.serversideWorldEyeRotationOrDefault(ship: Ship, default: Double): Double {
        if (this is ServerPlayer && this is IEntityDraggingInformationProvider && this.draggingInformation.isEntityBeingDraggedByAShip()) {
            if (this.draggingInformation.serverRelativePlayerYaw != null) {
                return ShipDraggingMath.yawToWorld(draggingInformation.supportRotation(ship), draggingInformation.serverRelativePlayerYaw!!)
            }
        }
        return default
    }

    private const val MAX_PATH_SAMPLES = 64
    internal const val TOUCH_MARGIN = 1.0E-3
    private const val MOVED_EPSILON = 1.0E-6
    private const val TICKS_PER_SECOND = 20.0
    private val serverCandidates = ArrayList<Entity>()
    private val clientCandidates = ArrayList<Entity>()
    // Per level, so a world left behind takes its ship ids with it
    private val serverPieces = WeakHashMap<Level, HashMap<ShipId, List<ShipPhysicalPiece>>>()
    private val clientPieces = WeakHashMap<Level, HashMap<ShipId, List<ShipPhysicalPiece>>>()
    private val anyEntity = EntityTypeTest.forClass(Entity::class.java)
    private val sweepable = Predicate<Entity> { !it.isPassenger && !movesThroughBlocks(it) && isDraggable(it) }
    private val sweepableHere = Predicate<Entity> { (it !is Player || it.isControlledByLocalInstance) && !it.isPassenger && !movesThroughBlocks(it) && isDraggable(it) }

    private fun movesThroughBlocks(entity: Entity) = entity.noPhysics || (entity as IEntityDraggingInformationProvider).draggingInformation.ticksThroughBlocks

    /**
     * Moves entities that a moving ship has entered by that ship's movement, so the hull pushes them instead of closing
     * over them. The world and other ships clip that move, so a squeezed entity still suffocates.
     */
    fun sweepEntitiesFromShips(level: Level) {
        val candidates = if (level.isClientSide) clientCandidates else serverCandidates
        val lastPieces = lastPieces(level)
        for (ship in level.shipObjectWorld.loadedShips) {
            if (ship.chunkClaimDimension != level.dimensionId) continue
            for (part in parts(ship, level)) sweepPart(level, ship, part, candidates)
            level.allShips.getSplitPieces(ship.id).let { if (it.isEmpty()) lastPieces.remove(ship.id) else lastPieces[ship.id] = it }
        }
        if (!level.isClientSide) ShipCollisionDamage.strike(level)
        lastPieces.keys.removeIf { level.shipObjectWorld.loadedShips.getById(it) == null }
    }

    private fun sweepPart(level: Level, ship: Ship, part: Part, candidates: MutableList<Entity>) {
        val shift = part.previous.transformPosition(part.pivot, Vector3d()).distance(part.current.transformPosition(part.pivot, Vector3d()))
        val turn = turn(part)
        val travel = shift + turn * part.reach
        if (!travel.isFinite() || travel < MOVED_EPSILON) return
        // A hull that moved far in one step can pass an entity that neither its old nor its new box holds
        val area = BugFixUtil.sweepQueryBounds(
            part.box.toMinecraft().minmax(part.previousBox.toMinecraft()).inflate(part.reach * (1.0 - cos(turn / 2.0)))
        ) ?: return
        // Per metre from the turn's centre, the most an arc bows away from the straight way between two points a quarter of it apart
        val bow = 1.0 - cos(turn / 8.0)
        val centre = part.current.transformPosition(part.pivot, Vector3d())
        val pace = if (level.isClientSide) 0.0 else ShipCollisionDamage.pace(ship, part.piece, shift, turn, centre, part.reach)
        ShipyardEntityQueryContext.runWorldOnlyQuery(area) {
            level.getEntities(anyEntity, area, if (level.isClientSide) sweepableHere else sweepable, candidates)
        }
        for (entity in candidates) {
            val info = (entity as IEntityDraggingInformationProvider).draggingInformation
            if (info.lastShipStoodOn == ship.id && info.isEntityBeingDraggedByAShip()) continue
            val carried = info.isEntityBeingDraggedByAShip()
            if (level.isClientSide && carried && info.usesShipInterpolation && !entity.isControlledByLocalInstance) continue
            val movement = ShipDraggingMath.movement(Vector3d(entity.x, entity.y, entity.z), part.previous.invert(Matrix4d()), part.current)
                .let { if (carried) Vector3d(it).sub(info.addedMovementLastTick) else it }
            // Only a hull that moved into the entity pushes it: the entity was less deep at its place against last tick's hull
            val box = entity.boundingBox
            val was = box.move(movement.x(), movement.y(), movement.z())
            // A turning hull takes the entity's place along an arc, not the straight way between its ends
            val along = { share: Double -> motionAfter(part, entity, share).apply { if (carried) fma(-share, info.addedMovementLastTick) } }
            val path = (1..3).fold(box.minmax(was)) { bounds, quarter ->
                along(quarter / 4.0).let { bounds.minmax(box.move(it.x(), it.y(), it.z())) }
            }.inflate(TOUCH_MARGIN + bow * (centre.distance(entity.x, entity.y, entity.z) + box.size))
            val query = EntityShipCollisionUtils.createShipCollisionQuery(entity, path, level, ship.id, part.piece)
            if (query.isEmpty) continue
            val depthWas = query.penetrationResponse(was.minX, was.minY, was.minZ, was.maxX, was.maxY, was.maxZ).lengthSquared()
            val inside = query.penetrationResponse(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
            val depth = inside.lengthSquared()
            val struck = !level.isClientSide && entity is LivingEntity
            val touched = depthWas > 0.0 || (level.isClientSide || struck) &&
                was.inflate(TOUCH_MARGIN).let { query.penetrationResponse(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ).lengthSquared() > 0.0 }
            val met = struck && ShipCollisionDamage.meet(entity, ship, depth > 0.0 || touched)
            // The way is as long as the hull's shift and turn take it, even where they cancel at its ends
            val way = shift + turn * centre.distance(entity.x, entity.y, entity.z) + if (carried) info.addedMovementLastTick.length() else 0.0
            val reached = if (depthWas == 0.0) shareAfterContact(query, box, way, along) else 1.0
            val share = if (depthWas == 0.0) reached else if (depth > depthWas) 1.0 else 0.0
            // An overlap too shallow to search is still separated
            if (share == 0.0 && (depthWas > 0.0 || depth == 0.0)) continue
            val clipped = EntityShipCollisionUtils.adjustShipDraggingMovement(entity, ship.id,
                if (share < 1.0) along(share) else Vector3d(movement), part.piece).movement
            entity.setPos(entity.x + clipped.x(), entity.y + clipped.y(), entity.z + clipped.z())
            (((entity as? ServerPlayer) ?: (entity.controllingPassenger as? ServerPlayer))?.connection as? ShipMovementListener)?.`vs$onShipDrag`(entity, clipped)
            info.sweptBy = ship.id
            info.sweptPiece = part.piece
            info.ticksSinceSwept = 0
            info.sweptElasticity = contactElasticity(entity, part.current.invert(Matrix4d()), ship)
            val normal = (if (depth > 0.0) inside else Vector3d(movement)).normalize()
            val contact = contactPoint(entity, normal)
            // A carried entity's motion is its own on the ship that carries it
            val carrier = if (carried) info.lastShipStoodOn?.let { level.shipObjectWorld.allShips.getById(it) }?.let { hullVelocity(it, info.supportPiece, contact) } else null
            val velocity = hullVelocity(ship, part.piece, contact).apply { carrier?.let { sub(it) } }
            if (struck) {
                // The face first met, not the shallowest way out; a deck under the entity makes a landing
                val face = along(reached).let { box.move(it.x(), it.y(), it.z()).inflate(TOUCH_MARGIN) }
                    .let { query.penetrationResponse(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }
                ShipCollisionDamage.contact(entity, ship, part.current.invert(Matrix4d()), pace > 0.0 && depthWas == 0.0 && !touched && !met,
                    if (face.lengthSquared() > 0.0) face.normalize() else normal, velocity, carrier, contact, pace)
            }
            keepMomentum(entity, info, velocity.let { v -> movement.dot(v).let { if (it < 0.0) v.fma(-it / movement.lengthSquared(), movement) else v } })
            // Drawn in the hull's frame, the entity moves when the drawn hull reaches it; a piece is not drawn by that frame
            if (level.isClientSide && part.piece == null && !carried) {
                info.presentedDragShip = ship.id
                if (!touched && reached > 0.0 && reached < 1.0) info.sweptContactTime = 1.0 - reached
            }
        }
        candidates.clear()
    }

    /**
     * A rigidly moving part of a ship this tick: the ship itself, or one of its split [piece]s, with its two poses, its
     * world boxes at both, and its size.
     */
    private class Part(val piece: ShipPhysicalPiece?, val previous: Matrix4dc, val current: Matrix4dc, val box: AABBdc,
        val previousBox: AABBdc, val pivot: Vector3dc, val reach: Double)

    private fun lastPieces(level: Level) = (if (level.isClientSide) clientPieces else serverPieces).getOrPut(level) { HashMap() }

    private fun parts(ship: Ship, level: Level): List<Part> {
        val pieces = level.allShips.getSplitPieces(ship.id)
        val last = lastPieces(level)[ship.id].orEmpty()
        // As dragging does: the last piece whose image of this part's point lies closest, or the ship's last pose carried
        // as the part is carried from the ship, whichever lies closer
        fun previous(toWorld: Matrix4dc, center: Vector3dc): Matrix4dc {
            val anchor = Matrix4d(toWorld).invert().transformPosition(center, Vector3d())
            val carried = Matrix4d(toWorld).mul(ship.worldToShip).mul(ship.prevTickTransform.shipToWorld)
            return (last.map { it.shipToWorld } + carried).minBy { it.transformPosition(anchor, Vector3d()).distanceSquared(center) }
        }
        if (pieces.isEmpty()) {
            val previous = previous(ship.shipToWorld, ship.worldAABB.center(Vector3d()))
            val bounds = ship.shipAABB?.toAABBd(AABBd())
            val reach = bounds?.let { Vector3d(it.maxX - it.minX, it.maxY - it.minY, it.maxZ - it.minZ).length() * ship.transform.shipToWorldScaling.x() } ?: 0.0
            return listOf(Part(null, previous, ship.shipToWorld, ship.worldAABB, bounds?.transform(previous) ?: ship.worldAABB,
                ship.transform.positionInShip, reach))
        }
        return pieces.map { piece ->
            val center = piece.worldBounds.center(Vector3d())
            val previous = previous(piece.shipToWorld, center)
            val bounds = piece.worldBounds
            Part(piece, previous, piece.shipToWorld, bounds, bounds.transform(Matrix4d(previous).mul(piece.worldToShip), AABBd()),
                piece.worldToShip.transformPosition(center, Vector3d()),
                Vector3d(bounds.maxX() - bounds.minX(), bounds.maxY() - bounds.minY(), bounds.maxZ() - bounds.minZ()).length())
        }
    }

    private fun carrySwept(entity: Entity, info: EntityDraggingInformation) {
        val level = entity.level()
        val sweeper = level.shipObjectWorld.allShips.getById(info.sweptBy ?: return)
        val from = info.sweptPosition
        if (sweeper == null || from == null) return run { info.sweptBy = null }
        val (part, step, normal) = parts(sweeper, level).firstNotNullOfOrNull { candidate ->
            val step = ShipDraggingMath.movement(from, candidate.previous.invert(Matrix4d()), candidate.current)
            // Where the hull last left the entity, against last tick's hull
            val was = entity.boundingBox.move(from.x() - entity.x + step.x(), from.y() - entity.y + step.y(), from.z() - entity.z + step.z()).inflate(TOUCH_MARGIN)
            val normal = EntityShipCollisionUtils.createShipCollisionQuery(entity, was, level, sweeper.id, candidate.piece)
                .penetrationResponse(was.minX, was.minY, was.minZ, was.maxX, was.maxY, was.maxZ)
            if (normal.lengthSquared() > 0.0) Triple(candidate, step, normal.normalize()) else null
        } ?: return run { info.sweptBy = null }
        // The hull pushes along its face's normal by what the entity's own motion since has not covered
        val reach = step.dot(normal)
        val push = reach - normal.dot(entity.x - from.x(), entity.y - from.y(), entity.z - from.z())
        // A hull that moves away from the entity, or an entity further ahead than the hull moves in a tick, is out of its reach
        if (reach < -MOVED_EPSILON || push < -reach) return run { info.sweptBy = null }
        if (push > 0.0) {
            val clipped = EntityShipCollisionUtils.adjustShipDraggingMovement(entity, sweeper.id, Vector3d(normal).mul(push), part.piece).movement
            entity.setPos(entity.x + clipped.x(), entity.y + clipped.y(), entity.z + clipped.z())
            (((entity as? ServerPlayer) ?: (entity.controllingPassenger as? ServerPlayer))?.connection as? ShipMovementListener)?.`vs$onShipDrag`(entity, clipped)
            keepMomentum(entity, info, normal.mul(maxOf(0.0, hullVelocity(sweeper, part.piece, contactPoint(entity, normal)).dot(normal))))
        }
        // Ahead of the hull, the entity's place against it moves on with the hull
        else info.sweptPosition = Vector3d(from).add(step)
        info.sweptPiece = part.piece
        info.ticksSinceSwept = 0
        if (!level.isClientSide && entity is LivingEntity) ShipCollisionDamage.meet(entity, sweeper, true)
        if (level.isClientSide && part.piece == null) info.presentedDragShip = sweeper.id
    }

    /** How [part] carries the point of [entity] over the last [share] of this tick, along its true path. */
    private fun motionAfter(part: Part, entity: Entity, share: Double): Vector3d {
        val currentRotation = part.current.getUnnormalizedRotation(Quaterniond()).normalize()
        val rotation = part.previous.getUnnormalizedRotation(Quaterniond()).normalize().slerp(currentRotation, 1.0 - share)
        val currentCenter = part.current.transformPosition(part.pivot, Vector3d())
        val center = part.previous.transformPosition(part.pivot, Vector3d()).lerp(currentCenter, 1.0 - share)
        val point = Vector3d(entity.x, entity.y, entity.z)
        val local = rotation.transformInverse(Vector3d(point).sub(center))
        return currentRotation.transform(local).add(currentCenter).sub(point)
    }

    // A rotation is also its quaternion negated, whose angle is the long way round
    private fun turn(part: Part) = part.previous.getUnnormalizedRotation(Quaterniond()).normalize()
        .difference(part.current.getUnnormalizedRotation(Quaterniond()).normalize(), Quaterniond()).angle().let { minOf(it, 2.0 * PI - it) }

    /**
     * The share of this tick left after a hull that passed [box] first met it, or 0 if it never did. [box] moved by
     * [along] a share is the entity's place against the hull as it stood that share of the tick ago, so larger shares
     * are earlier; [length] is how long that way is.
     */
    private fun shareAfterContact(query: ShipCollisionQuery, box: AABB, length: Double, along: (Double) -> Vector3dc): Double {
        fun inHull(t: Double): Boolean {
            val place = along(t)
            val b = box.move(place.x(), place.y(), place.z()).deflate(1.0E-3)
            return query.penetrationResponse(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ).lengthSquared() > 0.0
        }
        val samples = maxOf(1, minOf(MAX_PATH_SAMPLES, Mth.ceil(length * 2.0 / minOf(box.xsize, box.ysize, box.zsize))))
        // The earliest sample in the hull, so a hull with two walls is met at its first
        val first = (samples - 1 downTo 1).firstOrNull { inHull(it.toDouble() / samples) }
        if (first == null && !inHull(0.0)) return 0.0
        var inside = (first ?: 0).toDouble() / samples
        var clear = ((first ?: 0) + 1).toDouble() / samples
        repeat(16) {
            val mid = (inside + clear) * 0.5
            if (inHull(mid)) inside = mid else clear = mid
        }
        return inside
    }

    /**
     * The velocity per tick of [ship], or its [piece], at the point [at], from the ship's own motion, not from how far
     * its copy moved this tick, which after a stall covers many ticks.
     */
    internal fun hullVelocity(ship: Ship, piece: ShipPhysicalPiece?, at: Vector3dc): Vector3d {
        // A piece moves as the ship does, turned as the piece is turned from it
        val toShip = piece?.let { Matrix4d(ship.shipToWorld).mul(it.worldToShip) }
        val point = Vector3d(at).also { toShip?.transformPosition(it) }
        val velocity = Vector3d(ship.angularVelocity).cross(point.sub(ship.transform.positionInWorld)).add(ship.velocity)
        toShip?.invert()?.transformDirection(velocity)
        return velocity.div(TICKS_PER_SECOND)
    }

    /** The middle of [entity]'s side that meets a hull whose face points along [normal]. */
    private fun contactPoint(entity: Entity, normal: Vector3dc): Vector3d = entity.boundingBox.let {
        Vector3d(it.center.x - normal.x() * it.xsize / 2, it.center.y - normal.y() * it.ysize / 2, it.center.z - normal.z() * it.zsize / 2)
    }

    /**
     * Remembers where a hull moving at [velocity] left [entity], and gives the entity that velocity scaled by the
     * hull's elasticity, so it moves on by itself when the hull slows.
     */
    private fun keepMomentum(entity: Entity, info: EntityDraggingInformation, velocity: Vector3dc) {
        info.sweptPosition = Vector3d(entity.x, entity.y, entity.z)
        val speed = velocity.length()
        if (speed == 0.0 || !speed.isFinite()) return
        val direction = Vec3(velocity.x() / speed, velocity.y() / speed, velocity.z() / speed)
        val missing = speed * info.sweptElasticity - entity.deltaMovement.dot(direction)
        if (missing <= 0.0) return
        entity.deltaMovement = entity.deltaMovement.add(direction.scale(missing))
        entity.hasImpulse = true
    }

    @JvmOverloads
    fun contactElasticity(entity: Entity, worldToShip: Matrix4dc, ship: Ship? = null): Double {
        val level = entity.level()
        val local = BugFixUtil.shipCollisionBounds(
            entity.boundingBox.inflate(TOUCH_MARGIN).toJOML().transform(worldToShip), ship?.shipAABB
        ) ?: return 0.0
        var elasticity = 0.0
        for (pos in BlockPos.betweenClosed(Mth.floor(local.minX), Mth.floor(local.minY), Mth.floor(local.minZ),
            Mth.floor(local.maxX), Mth.floor(local.maxY), Mth.floor(local.maxZ))) {
            val state = level.getBlockState(pos)
            if (state.isAir) continue
            val value = if (level.isClientSide) ClientBlockStateInfo.getBlockInfo(state)?.elasticity
                else MassDatapackResolver.getBlockStateElasticity(state)
            elasticity = maxOf(elasticity, value ?: VSGameConfig.SERVER.defaultBlockElasticity)
        }
        return elasticity.coerceAtMost(1.0)
    }

    /**
     * A ship but [except] whose hull [entity] overlaps and did not overlap at [from], as vanilla's check for a move into
     * blocks, which does not see ship blocks.
     */
    fun shipMovedInto(entity: Entity, from: Vec3, except: Long?): Long? {
        if (entity.noPhysics || (entity as? LivingEntity)?.isSleeping == true || entity.position() == from) return null
        val box = entity.boundingBox.deflate(TOUCH_MARGIN)
        val was = box.move(from.x - entity.x, from.y - entity.y, from.z - entity.z)
        val level = entity.level()
        fun overlaps(bounds: AABB, ship: Long) = EntityShipCollisionUtils.createShipCollisionQuery(entity, bounds, level, ship)
            .penetrationResponse(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ).lengthSquared() > 0.0
        return level.shipObjectWorld.loadedShips.getIntersecting(box.toJOML(), level.dimensionId)
            .firstOrNull { it.id != except && overlaps(box, it.id) && !overlaps(was, it.id) }?.id
    }

    /**
     * Check if the given entity should be dragged. Shipyard entities and ones marked as non-draggable return false.
     */
    @JvmStatic
    fun isDraggable(entity: Entity): Boolean = eligible(entity, false)

    @JvmStatic
    fun isPresentable(entity: Entity): Boolean = eligible(entity, true)

    internal fun hasWorldSupport(info: EntityDraggingInformation, presentation: Boolean): Boolean =
        info.supportPiece != null || presentation && info.presentedPiece?.let { it.current.shipId == info.presentedDragShip } == true

    private fun eligible(entity: Entity, presentation: Boolean): Boolean {
        val provider = entity as? IEntityDraggingInformationProvider ?: return false
        if (!provider.`vs$shouldDrag`()) return false
        return !VSEntityManager.isShipyardEntity(entity) ||
            (hasWorldSupport(provider.draggingInformation, presentation) && !entity.level().isBlockInShipyard(entity.blockPosition()))
    }
}
