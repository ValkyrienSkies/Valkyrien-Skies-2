package org.valkyrienskies.mod.common.util

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.Mth
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBi
import org.valkyrienskies.core.api.bodies.VsBody
import org.valkyrienskies.core.api.bodies.shape.BodyShapeData
import org.valkyrienskies.core.api.ships.LoadedShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.core.internal.collision.VsiConvexPolygonc
import org.valkyrienskies.core.internal.collision.createPolygonsFromBodyShapeData
import org.valkyrienskies.core.util.extend
import org.valkyrienskies.core.util.toAABBd
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getLoadedShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.mixinducks.client.world.ClientChunkCacheDuck
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import org.valkyrienskies.mod.util.BugFixUtil
import java.util.concurrent.ConcurrentHashMap

object EntityShipCollisionUtils {

    /**
     * Tracks recently-spawned ships by their ID and the tick they were created.
     * Ships in this grace period are excluded from unloaded-ship collision checks
     * to prevent freezing the player when a new ship is assembled nearby but its
     * chunks haven't loaded yet.
     */
    private val recentlySpawnedShips = ConcurrentHashMap<ShipId, Long>()
    private const val SPAWN_GRACE_PERIOD_TICKS = 100L // ~5 seconds
    private const val PLAYER_UNLOADED_SHIP_BLOCK_TIMEOUT_TICKS = 200L // ~10 seconds

    @JvmStatic
    fun markShipAsRecentlySpawned(shipId: ShipId, currentTick: Long) {
        recentlySpawnedShips[shipId] = currentTick
    }

    @JvmStatic
    fun cleanupExpiredGracePeriods(currentTick: Long) {
        recentlySpawnedShips.entries.removeIf { (_, spawnTick) ->
            currentTick - spawnTick > SPAWN_GRACE_PERIOD_TICKS
        }
    }

    @JvmStatic
    fun clearSpawnGracePeriods() {
        recentlySpawnedShips.clear()
    }

    @JvmStatic
    fun isInSpawnGracePeriod(shipId: ShipId): Boolean {
        return recentlySpawnedShips.containsKey(shipId)
    }

    private fun shouldBlockPlayerForUnloadedShip(entity: Entity, ship: Ship, currentTick: Long): Boolean {
        if (entity !is Player) {
            return true
        }
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        // When this ship started holding the player, and when it last did. The hold ends after the timeout.
        // A record is removed only once the ship loads around the player, so on the client an old unused record starts a new hold.
        val blocked = (info.unloadedShipHolds ?: HashMap<ShipId, LongArray>().also { info.unloadedShipHolds = it }).compute(ship.id) { _, old ->
            if (old == null || entity.isLocalPlayer && currentTick - old[1] > PLAYER_UNLOADED_SHIP_BLOCK_TIMEOUT_TICKS) longArrayOf(currentTick, currentTick)
            else old.also { it[1] = currentTick }
        }!!
        return currentTick - blocked[0] <= PLAYER_UNLOADED_SHIP_BLOCK_TIMEOUT_TICKS
    }

    private fun shouldBlockPlayerForClientShipSync(entity: Entity, currentTick: Long): Boolean {
        if (entity !is Player) {
            return true
        }
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        val firstBlockedTick = info.shipSyncHoldStart ?: currentTick.also { info.shipSyncHoldStart = it }
        return currentTick - firstBlockedTick <= PLAYER_UNLOADED_SHIP_BLOCK_TIMEOUT_TICKS
    }

    private const val PARTICLE_COLLISION_BOX_EXPANSION = 0.00390625 //1.0 / 256.0
    private const val COLLISION_SEARCH_MARGIN = 0.1

    /** The box [adjustEntityMovementForShipCollisions] searches for ships, for a particle. */
    fun shipSearchBox(particleBox: AABB, movement: Vec3): AABB =
        particleBox.inflate(COLLISION_SEARCH_MARGIN).expandTowards(movement)

    private val collider = vsCore.entityPolygonCollider

    private fun getShipyardChunkAABBAround(ship: Ship): AABBi {
        val box = AABBi()
        // Since we don't know how big the ship is vertically we'll just have to trust the shipAABB and add some margin of error.
        val minY = (ship.shipAABB?.minY() ?: Mth.floor(ship.transform.position.y())) - 16
        val maxY = (ship.shipAABB?.maxY() ?: Mth.ceil(ship.transform.position.y())) + 16
        ship.activeChunksSet.forEach { x, z ->
            val minX = SectionPos.sectionToBlockCoord(x)
            val minZ = SectionPos.sectionToBlockCoord(z)
            val maxX = SectionPos.sectionToBlockCoord(x, 15)
            val maxZ = SectionPos.sectionToBlockCoord(z, 15)
            box.union(minX, minY, minZ).union(maxX, maxY, maxZ)
        }
        return box
    }

    private fun getAllShipsIntersectingEvenIfNotYetFullyLoaded(level: Level, aabb: AABBd): List<Ship> {
        // Includes both unloaded ships AND loaded ships, because a ship can be in `loadedShips`
        // (metadata received from server) before its block chunks have arrived on the client.
        // The downstream areAllChunksLoaded check distinguishes the two.
        // KNOWN REGRESSION (re-opens commit bfe4d328 "fix player falling through ship on world
        // load"): the spatial index keys ships on their worldAABB, which can be stale/too-small for a
        // ship that was just loaded — so such a ship may be missed here until its bounds update,
        // briefly letting an entity fall through it. Accepted deliberately for the perf win; the
        // proper fix is a spatial index keyed on activeChunks-derived world bounds, not worldAABB.
        return level.allShips.getIntersecting(aabb, level.dimensionId).filter { ship ->
            level.allShips.getSplitPieces(ship.id).isNotEmpty() ||
                getShipyardChunkAABBAround(ship).toAABBd(AABBd()).transform(ship.shipToWorld).intersectsAABB(aabb)
        }
    }

    @JvmStatic
    fun isCollidingWithUnloadedShips(entity: Entity): Boolean {
        val level = entity.level()

        if (level is ServerLevel || (level.isClientSide && level is ClientLevel)) {
            // The player's own tick count: a new client level's game time jumps when the server's time arrives
            val currentTick = entity.tickCount.toLong()
            if (level.isClientSide && level is ClientLevel && !level.shipObjectWorld.isSyncedWithServer) {
                return shouldBlockPlayerForClientShipSync(entity, currentTick)
            }

            val aabb = (if (entity !is Player || entity.onGround()) entity.boundingBox else entity.boundingBox.expandTowards(entity.deltaMovement)).toJOML()
            val info = (entity as IEntityDraggingInformationProvider).draggingInformation
            return getAllShipsIntersectingEvenIfNotYetFullyLoaded(level, aabb)
                .all { ship ->
                    // Skip collision check for recently-spawned ships whose chunks are still
                    // loading. Without this, spawning a new ship near a player would freeze
                    // them because isCollidingWithUnloadedShips returns true (the new ship's
                    // chunks haven't loaded yet), which cancels all entity movement.
                    // This must be checked BEFORE vs_isKnownShip, because the player won't
                    // know about a brand-new ship yet either.
                    if (isInSpawnGracePeriod(ship.id)) {
                        return@all true // pretend it's loaded → don't block movement
                    }
                    // A player this ship already drags is not frozen waiting for it to load
                    if (entity is Player && info.isEntityBeingDraggedByAShip() && info.lastShipStoodOn == ship.id) return@all true
                    if (entity is PlayerKnownShipsDuck && !entity.vs_isKnownShip(ship.id)) {
                        return@all !shouldBlockPlayerForUnloadedShip(entity, ship, currentTick)
                    }
                    val pieces = level.allShips.getSplitPieces(ship.id)
                    val chunksLoaded = if (pieces.isEmpty()) areAllChunksLoaded(ship, AABBd(aabb).transform(ship.worldToShip), level)
                        else pieces.all { !it.worldBounds.intersectsAABB(aabb) || areAllChunksLoaded(ship, AABBd(aabb).transform(it.worldToShip), level) }
                    if (chunksLoaded) {
                        info.unloadedShipHolds?.remove(ship.id)
                        return@all true
                    }
                    !shouldBlockPlayerForUnloadedShip(entity, ship, currentTick)
                }
                .not()
        }

        return false
    }

    private fun areAllChunksLoaded(ship: Ship, aABB: AABBdc, level: Level): Boolean {
        val minX = (Mth.floor(aABB.minX() - 1.0E-7) - 1) shr 4
        val maxX = (Mth.floor(aABB.maxX() + 1.0E-7) + 1) shr 4
        val minZ = (Mth.floor(aABB.minZ() - 1.0E-7) - 1) shr 4
        val maxZ = (Mth.floor(aABB.maxZ() + 1.0E-7) + 1) shr 4
        // Client getChunk returns an empty placeholder for shipyard chunks that have not arrived
        val clientShipChunks = (level.chunkSource as? ClientChunkCacheDuck)?.`vs$getShipChunks`()

        for (chunkX in minX..maxX) {
            for (chunkZ in minZ..maxZ) {
                if (ship.activeChunksSet.contains(chunkX, chunkZ) &&
                    if (clientShipChunks != null) !clientShipChunks.containsKey(ChunkPos.asLong(chunkX, chunkZ))
                    else level.getChunkForCollisions(chunkX, chunkZ) == null
                ) {
                    return false
                }
            }
        }

        return true
    }

    // Entities this close to a block's collision shape are considered touching the block
    const val TOUCHING = 1.0 / 16.0

    fun isTouchingBlock(entity: Entity, ship: Ship, state: BlockState, pos: BlockPos): Boolean {
        val overlap = ShipBoxOverlap(ship, entity.boundingBox.inflate(TOUCHING))
        return state.getCollisionShape(entity.level(), pos).toAabbs().map { it.move(pos) }
            .any { overlap.overlaps(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }
    }

    @JvmStatic
    fun isInsideShipWall(level: Level, bounds: AABB): Boolean {
        val worldBox = bounds.toJOML()
        for (ship in level.shipObjectWorld.loadedShips.getIntersecting(worldBox, level.dimensionId)) {
            val pieces = level.allShips.getSplitPieces(ship.id)
            fun overlaps(toShip: Matrix4dc, piece: ShipPhysicalPiece?): Boolean {
                val local = worldBox.transform(toShip, AABBd()).toMinecraft()
                var query: ShipCollisionQuery? = null
                var shapes: ShipCollisionQuery.ShipShapes? = null
                for (pos in BlockPos.betweenClosed(Mth.floor(local.minX), Mth.floor(local.minY), Mth.floor(local.minZ),
                    Mth.floor(local.maxX), Mth.floor(local.maxY), Mth.floor(local.maxZ))) {
                    val state = level.getBlockState(pos)
                    if (!state.isSuffocating(level, pos)) continue
                    for (box in state.getCollisionShape(level, pos).toAabbs()) {
                        val block = box.move(pos)
                        if (!block.intersects(local)) continue
                        if (piece != null) {
                            if (ClippedShipBox.clip(block.toJOML(), piece)?.intersects(worldBox) == true) return true
                            continue
                        }
                        // The local box grows on a rotated ship, so test these blocks against the world box exactly
                        if (shapes == null) {
                            query = ShipCollisionQuery()
                            shapes = query.addShip(ship.shipToWorld)
                        }
                        shapes.addBox(block.minX, block.minY, block.minZ, block.maxX, block.maxY, block.maxZ)
                    }
                }
                return query != null && query.penetrationResponse(bounds.minX, bounds.minY, bounds.minZ,
                    bounds.maxX, bounds.maxY, bounds.maxZ).lengthSquared() > 0.0
            }
            if (pieces.isEmpty()) {
                if (overlaps(ship.worldToShip, null)) return true
            } else if (pieces.any { it.worldBounds.intersectsAABB(worldBox) && overlaps(it.worldToShip, it) }) return true
        }
        return false
    }

    @JvmStatic
    fun overlapsAnyActiveChunk(ship: Ship, aABB: AABBdc): Boolean {
        val minX = (Mth.floor(aABB.minX() - 1.0E-7) - 1) shr 4
        val maxX = (Mth.floor(aABB.maxX() + 1.0E-7) + 1) shr 4
        val minZ = (Mth.floor(aABB.minZ() - 1.0E-7) - 1) shr 4
        val maxZ = (Mth.floor(aABB.maxZ() + 1.0E-7) + 1) shr 4

        for (chunkX in minX..maxX) {
            for (chunkZ in minZ..maxZ) {
                if (ship.activeChunksSet.contains(chunkX, chunkZ)) {
                    return true
                }
            }
        }

        return false
    }

    @JvmStatic
    fun mayShipIntersectLocalAabb(ship: Ship, aABB: AABBdc): Boolean {
        val shipAabb = ship.shipAABB ?: return false
        return shipAabb.minX() <= aABB.maxX() &&
            shipAabb.maxX() >= aABB.minX() &&
            shipAabb.minY() <= aABB.maxY() &&
            shipAabb.maxY() >= aABB.minY() &&
            shipAabb.minZ() <= aABB.maxZ() &&
            shipAabb.maxZ() >= aABB.minZ() &&
            overlapsAnyActiveChunk(ship, aABB)
    }

    @JvmStatic
    fun mayShipIntersectLocalAabb(body: VsBody, aABB: AABBdc): Boolean {
        val shipAabb = body.aabb ?: return false
        return shipAabb.minX() <= aABB.maxX() &&
            shipAabb.maxX() >= aABB.minX() &&
            shipAabb.minY() <= aABB.maxY() &&
            shipAabb.maxY() >= aABB.minY() &&
            shipAabb.minZ() <= aABB.maxZ() &&
            shipAabb.maxZ() >= aABB.minZ()
    }

    /**
     * @return [movement] modified such that the entity collides with ships: with [shipsToTest], or with those the ship index finds when it is null.
     */
    @JvmOverloads
    fun adjustEntityMovementForShipCollisions(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        world: Level,
        excludedShip: ShipId? = null,
        shipsToTest: Iterable<LoadedShip>? = null
    ): Vec3 {
        // Inflate the bounding box more for players than other entities, to give players a better collision result.
        // Note that this increases the cost of doing collision, so we only do it for the players
        val inflation = if (entity is Player) 0.5 else COLLISION_SEARCH_MARGIN
        val stepHeight: Double = entity?.maxUpStep()?.toDouble() ?: 0.0
        // Add [max(stepHeight - inflation, 0.0)] to search for polygons we might collide with while stepping

        // This part was slightly changed to inflate the bounding box in y-axis and adjust the center point. - Bunting_chj
        val collidingShipPolygons =
            shipPolygons(
                entity, movement,
                entityBoundingBox.inflate(inflation, inflation + stepHeight / 2, inflation)
                    .move(0.0, stepHeight / 2, 0.0),
                world, excludedShip, null, shipsToTest
            )

        if (collidingShipPolygons.isEmpty()) {
            return movement
        }

        val collisionBoundingBox = if (entity == null) {
            entityBoundingBox.inflate(PARTICLE_COLLISION_BOX_EXPANSION)
        } else {
            entityBoundingBox
        }

        val (newMovement, _) = collider.adjustEntityMovementForPolygonCollisions(
            movement.toJOML(), collisionBoundingBox.toJOML(), stepHeight, collidingShipPolygons, entity?.onGround() ?: false
        )
        return newMovement.toMinecraft()
    }

    @JvmStatic
    fun findSupportingShip(entity: Entity): Ship? = findSupport(entity, false, null)

    @JvmStatic
    @JvmOverloads
    fun recordSupportingShip(entity: Entity, onlyShip: ShipId? = null): Ship? = findSupport(entity, true, onlyShip)

    private fun findSupport(entity: Entity, record: Boolean, onlyShip: ShipId?): Ship? {
        val bounds = entity.boundingBox
        val feet = AABB(bounds.minX, bounds.minY - 0.01, bounds.minZ,
            bounds.maxX, bounds.minY + 0.01, bounds.maxZ).toJOML()
        val level = entity.level()
        val previous = (entity as IEntityDraggingInformationProvider).draggingInformation.lastShipStoodOn
        var support: Ship? = null
        var selectedPiece: ShipPhysicalPiece? = null
        for (ship in level.shipObjectWorld.loadedShips.getIntersecting(feet, level.dimensionId)) {
            if (onlyShip != null && ship.id != onlyShip) continue
            val pieces = level.allShips.getSplitPieces(ship.id)
            if (pieces.isNotEmpty()) {
                for (piece in pieces) {
                    val query = ShipCollisionQuery()
                    addPieceToQuery(query, entity, level, feet, piece)
                    if (query.hasStandingSupport(bounds.minX,bounds.minY,bounds.minZ,bounds.maxX,bounds.maxY,bounds.maxZ) &&
                        (support == null || ship.id == previous || (support.id != previous && ship.id < support.id))) {
                        support = ship
                        selectedPiece = piece
                    }
                }
                continue
            }
            val local = feet.transform(ship.worldToShip, AABBd()).toMinecraft()
            if (BugFixUtil.isCollisionBoxTooBig(local)) continue
            val query = ShipCollisionQuery()
            val shapes = query.addShip(ship.shipToWorld)
            for (shape in level.getBlockCollisions(entity, local)) shape.forAllBoxes(shapes::addBox)
            if (query.hasStandingSupport(bounds.minX, bounds.minY, bounds.minZ,
                    bounds.maxX, bounds.maxY, bounds.maxZ)) {
                if (ship.id == previous || support == null || (support.id != previous && ship.id < support.id)) {
                    support = ship
                    selectedPiece = null
                }
            }
        }
        if (record && support != null) {
            val info = entity.draggingInformation
            info.lastShipStoodOn = support.id
            info.supportPiece = selectedPiece
        }
        return support
    }

    data class DraggingCollisionResult(val movement: Vector3dc, val landedOnWorld: Boolean)

    @JvmOverloads
    fun adjustShipDraggingMovement(entity: Entity, carryingShip: ShipId, movement: Vector3dc,
        carrierPiece: ShipPhysicalPiece? = null): DraggingCollisionResult {
        val box = entity.boundingBox
        val level = entity.level()
        var landedOnWorld = false
        fun collideExternal(start: AABB, requested: Vector3dc): Vector3d {
            return MovementSubsteps.resolve(requested) { step, offset ->
                val bounds = start.move(offset.toMinecraft())
                val polygons = shipPolygons(entity, step.toMinecraft(), bounds, level, carryingShip, carrierPiece)
                val clipped = if (polygons.isEmpty()) step else collider.adjustEntityMovementForPolygonCollisions(
                    step, bounds.toJOML(), 0.0, polygons, false
                ).first
                val worldClipped = Entity.collideBoundingBox(entity, clipped.toMinecraft(), bounds, level,
                    level.getEntityCollisions(entity, bounds.expandTowards(clipped.toMinecraft()))).toJOML()
                if (ShipDraggingMath.landedOnWorld(clipped, worldClipped)) landedOnWorld = true
                worldClipped
            }
        }

        val resolved = collideExternal(box, movement)
        repeat(32) {
            val bounds = box.move(resolved.toMinecraft())
            val query = createShipCollisionQuery(entity, bounds, level, carryingShip)
            val correction = query.penetrationResponse(bounds.minX, bounds.minY, bounds.minZ,
                bounds.maxX, bounds.maxY, bounds.maxZ)
            if (correction.lengthSquared() < 1e-14) return DraggingCollisionResult(resolved, landedOnWorld)
            val clipped = collideExternal(bounds, correction)
            resolved.add(clipped)
            if (clipped.lengthSquared() < 1e-18) return DraggingCollisionResult(resolved, landedOnWorld)
        }
        return DraggingCollisionResult(resolved, landedOnWorld)
    }

    /**
     * Clips [movement] so [entityBoundingBox] collides with [shape].
     *
     * [shapeToWorld] transforms the VS-Core shape from its model space into Minecraft world space. Curved primitives
     * are approximated by VS-Core's convex primitive collision polygons.
     */
    @JvmStatic
    @JvmOverloads
    fun adjustEntityMovementForPrimitiveShapeCollision(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        shape: BodyShapeData,
        shapeToWorld: Matrix4dc? = null,
        shapeShipFrom: ShipId? = null,
        radialSegments: Int = 12,
        sphereRings: Int = 6
    ): Vec3 {
        val inflation = if (entity is Player) 0.5 else COLLISION_SEARCH_MARGIN
        val stepHeight = entity?.maxUpStep()?.toDouble() ?: 0.0
        val queryBox = entityBoundingBox.inflate(inflation, inflation + stepHeight / 2.0, inflation)
            .move(0.0, stepHeight / 2.0, 0.0)

        val collidingPolygons = getPrimitiveShapePolygonsCollidingWithEntity(
            movement,
            queryBox,
            shape,
            shapeToWorld,
            shapeShipFrom,
            radialSegments,
            sphereRings
        )
        if (collidingPolygons.isEmpty()) return movement

        val collisionBoundingBox = if (entity == null) {
            entityBoundingBox.inflate(PARTICLE_COLLISION_BOX_EXPANSION)
        } else {
            entityBoundingBox
        }

        return adjustEntityMovementForPrimitiveShapePolygons(
            entity,
            movement,
            collisionBoundingBox,
            collidingPolygons,
            stepHeight
        )
    }

    /**
     * Clips [movement] against already-created primitive collision polygons.
     */
    @JvmStatic
    @JvmOverloads
    fun adjustEntityMovementForPrimitiveShapePolygons(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        collidingPolygons: List<VsiConvexPolygonc>,
        stepHeight: Double = entity?.maxUpStep()?.toDouble() ?: 0.0,
        alreadyOnGround: Boolean = entity?.onGround() ?: false
    ): Vec3 {
        if (collidingPolygons.isEmpty()) return movement
        val (newMovement, _) = collider.adjustEntityMovementForPolygonCollisions(
            movement.toJOML(),
            entityBoundingBox.toJOML(),
            stepHeight,
            collidingPolygons,
            alreadyOnGround
        )
        return newMovement.toMinecraft()
    }

    /**
     * Returns primitive shape polygons whose world-space AABBs intersect the swept [entityBoundingBox].
     */
    @JvmStatic
    @JvmOverloads
    fun getPrimitiveShapePolygonsCollidingWithEntity(
        movement: Vec3,
        entityBoundingBox: AABB,
        shape: BodyShapeData,
        shapeToWorld: Matrix4dc? = null,
        shapeShipFrom: ShipId? = null,
        radialSegments: Int = 12,
        sphereRings: Int = 6
    ): List<VsiConvexPolygonc> {
        val sweptEntityBox = entityBoundingBox.expandTowards(movement).toJOML()
        return collider.createPolygonsFromBodyShapeData(shape, shapeToWorld, shapeShipFrom, radialSegments, sphereRings)
            .filter { sweptEntityBox.intersectsAABB(AABBd(it.aabb)) }
    }

    @JvmStatic
    fun adjustEntityMovementForShipyardEntityCollisions(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        world: Level
    ): Vec3 {
        val sweptBox = entityBoundingBox.expandTowards(movement).inflate(1.0e-7)
        val candidates = world.getEntities(entity, sweptBox) { other ->
            if (entity != null && !entity.canCollideWith(other)) return@getEntities false
            other.canBeCollidedWith()
        }
        if (candidates.isEmpty()) return movement

        val candidatesByShip = LinkedHashMap<Ship, MutableList<Entity>>()
        for (candidate in candidates) {
            val ship = world.getLoadedShipManagingPos(candidate.blockPosition()) ?: continue
            candidatesByShip.getOrPut(ship) { ArrayList() }.add(candidate)
        }
        if (candidatesByShip.isEmpty()) return movement

        var currentMovement = movement
        for ((ship, candList) in candidatesByShip) {
            currentMovement = clipMovementInShipLocalFrame(
                ship, candList, entityBoundingBox, currentMovement
            )
        }
        return currentMovement
    }

    private fun clipMovementInShipLocalFrame(
        ship: Ship,
        candidates: List<Entity>,
        playerWorldAabb: AABB,
        worldMovement: Vec3
    ): Vec3 {
        var playerLocal = AABBd(playerWorldAabb.toJOML()).transform(ship.worldToShip).toMinecraft()
        val movLocal = ship.worldToShip.transformDirection(worldMovement.toJOML(), Vector3d())
        var clippedX = movLocal.x
        var clippedY = movLocal.y
        var clippedZ = movLocal.z

        var combined: VoxelShape = Shapes.empty()
        for (candidate in candidates) {
            combined = Shapes.or(combined, Shapes.create(candidate.boundingBox))
        }

        if (clippedY != 0.0) {
            clippedY = combined.collide(Direction.Axis.Y, playerLocal, clippedY)
            if (clippedY != 0.0) playerLocal = playerLocal.move(0.0, clippedY, 0.0)
        }
        val zDominant = Math.abs(clippedX) < Math.abs(clippedZ)
        if (zDominant && clippedZ != 0.0) {
            clippedZ = combined.collide(Direction.Axis.Z, playerLocal, clippedZ)
            playerLocal = playerLocal.move(0.0, 0.0, clippedZ)
        }
        if (clippedX != 0.0) {
            clippedX = combined.collide(Direction.Axis.X, playerLocal, clippedX)
            if (!zDominant && clippedX != 0.0) playerLocal = playerLocal.move(clippedX, 0.0, 0.0)
        }
        if (!zDominant && clippedZ != 0.0) {
            clippedZ = combined.collide(Direction.Axis.Z, playerLocal, clippedZ)
        }

        val clippedWorld = ship.shipToWorld.transformDirection(
            Vector3d(clippedX, clippedY, clippedZ), Vector3d())
        return Vec3(clippedWorld.x, clippedWorld.y, clippedWorld.z)
    }

    @JvmOverloads
    fun createShipCollisionQuery(entity: Entity, worldBounds: AABB, world: Level, onlyShip: ShipId? = null,
        onlyPiece: ShipPhysicalPiece? = null): ShipCollisionQuery {
        val query = ShipCollisionQuery()
        val worldBox = worldBounds.toJOML()
        val localBox = AABBd()
        for (ship in world.shipObjectWorld.loadedShips.getIntersecting(worldBox, world.dimensionId)) {
            if (onlyShip != null && ship.id != onlyShip) continue
            val pieces = world.allShips.getSplitPieces(ship.id)
            if (pieces.isNotEmpty()) {
                for (piece in pieces) if (onlyPiece == null || piece === onlyPiece) addPieceToQuery(query, entity, world, worldBox, piece)
                continue
            }
            val transform = ship.transform
            worldBox.transform(transform.worldToShip, localBox)
            val localBounds = localBox.toMinecraft()
            if (BugFixUtil.isCollisionBoxTooBig(localBounds) || !mayShipIntersectLocalAabb(ship, localBox)) {
                continue
            }
            val shapes = query.addShip(transform.shipToWorld)
            for (shape in world.getBlockCollisions(entity, localBounds)) {
                shape.forAllBoxes(shapes::addBox)
            }
        }
        return query
    }

    @JvmOverloads
    fun getShipPolygonsCollidingWithEntity(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        world: Level,
        excludedShip: ShipId? = null
    ): List<VsiConvexPolygonc> = shipPolygons(entity, movement, entityBoundingBox, world, excludedShip, null)

    private fun shipPolygons(
        entity: Entity?, movement: Vec3, entityBoundingBox: AABB, world: Level,
        excludedShip: ShipId?, excludedPiece: ShipPhysicalPiece?, shipsToTest: Iterable<LoadedShip>? = null
    ): List<VsiConvexPolygonc> {
        if (world.shipObjectWorld.loadedShips.isEmpty()) {
            return emptyList()
        }

        val entityBoxWithMovement = entityBoundingBox.expandTowards(movement)
        val collidingPolygons: MutableList<VsiConvexPolygonc> = ArrayList()
        val entityBoundingBoxExtended = entityBoundingBox.toJOML().extend(movement.toJOML())
        val entityBoxWithMovementJoml = entityBoxWithMovement.toJOML()
        val entityBoundingBoxInShipCoordinates = AABBd()
        for (shipObject in shipsToTest ?: world.shipObjectWorld.loadedShips.getIntersecting(entityBoundingBoxExtended, world.dimensionId)) {
            if (shipObject.id == excludedShip && excludedPiece == null) continue
            val pieces = world.allShips.getSplitPieces(shipObject.id)
            if (pieces.isNotEmpty()) {
                for (piece in pieces) {
                    if (piece === excludedPiece) continue
                    forPieceBoxes(entity, world, entityBoxWithMovementJoml, piece, { box ->
                        collidingPolygons.add(collider.createPolygonFromAABB(box, piece.shipToWorld, shipObject.id))
                    }) {
                        collidingPolygons.add(collider.createPolygonFromPointsAndNormals(it.vertices, it.axes, null, shipObject.id))
                    }
                }
                continue
            }
            val shipTransform = shipObject.transform
            entityBoxWithMovementJoml.transform(shipTransform.worldToShip, entityBoundingBoxInShipCoordinates)
            if (BugFixUtil.isCollisionBoxTooBig(entityBoundingBoxInShipCoordinates.toMinecraft())) {
                // Box too large, skip it
                continue
            }
            if (!mayShipIntersectLocalAabb(shipObject, entityBoundingBoxInShipCoordinates)) {
                continue
            }
            val entityPolyInShipCoordinates: VsiConvexPolygonc = collider.createPolygonFromAABB(
                entityBoxWithMovementJoml,
                shipTransform.worldToShip
            )
            val shipBlockCollisionStream =
                world.getBlockCollisions(entity, entityBoundingBoxInShipCoordinates.toMinecraft())
            shipBlockCollisionStream.forEach { voxelShape: VoxelShape ->
                voxelShape.forAllBoxes { minX, minY, minZ, maxX, maxY, maxZ ->
                    val shipPolygon: VsiConvexPolygonc = vsCore.entityPolygonCollider.createPolygonFromAABB(
                        AABBd(minX, minY, minZ, maxX, maxY, maxZ),
                        shipTransform.shipToWorld,
                        shipObject.id
                    )
                    collidingPolygons.add(shipPolygon)
                }
            }
        }
        return collidingPolygons
    }

    private fun addPieceToQuery(query: ShipCollisionQuery, entity: Entity?, level: Level, bounds: AABBd, piece: ShipPhysicalPiece) {
        if (!piece.worldBounds.intersectsAABB(bounds)) return
        val shapes = query.addShip(piece.shipToWorld)
        forPieceBoxes(entity, level, bounds, piece, { b ->
            shapes.addBox(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)
        }) { query.addClipped(it.vertices, it.axes) }
    }

    private fun forPieceBoxes(entity: Entity?, level: Level, bounds: AABBd, piece: ShipPhysicalPiece,
        whole: (AABBd) -> Unit, accept: (ClippedShipBox) -> Unit) {
        if (!piece.worldBounds.intersectsAABB(bounds)) return
        val local = AABBd(bounds).intersection(piece.worldBounds).transform(piece.worldToShip).toMinecraft()
        if (BugFixUtil.isCollisionBoxTooBig(local)) return
        for (shape in level.getBlockCollisions(entity, local.inflate(1e-7))) {
            shape.forAllBoxes { x0,y0,z0,x1,y1,z1 ->
                val box = AABBd(x0,y0,z0,x1,y1,z1)
                when (ClippedShipBox.classify(box, piece)) {
                    ClippedShipBox.Location.RETAINED -> whole(box)
                    ClippedShipBox.Location.CUT -> ClippedShipBox.clip(box, piece)?.takeIf { it.intersects(bounds) }?.let(accept)
                    ClippedShipBox.Location.REMOVED -> Unit
                }
            }
        }
    }

    fun getBodyPolygonsCollidingWithEntity(
        entity: Entity?,
        movement: Vec3,
        entityBoundingBox: AABB,
        world: Level
    ): List<VsiConvexPolygonc> {
        if (world.shipObjectWorld.allBodies.isEmpty()) {
            return emptyList()
        }

        val entityBoxWithMovement = entityBoundingBox.expandTowards(movement)
        val collidingPolygons: MutableList<VsiConvexPolygonc> = ArrayList()
        val entityBoundingBoxExtended = entityBoundingBox.toJOML().extend(movement.toJOML())
        val entityBoxWithMovementJoml = entityBoxWithMovement.toJOML()
        val entityBoundingBoxInShipCoordinates = AABBd()
        for (shipObject in world.shipObjectWorld.allBodies.getIntersecting(entityBoundingBoxExtended, world.dimensionId)) {
            val shipTransform = shipObject.kinematics.transform
            entityBoxWithMovementJoml.transform(shipTransform.toModel, entityBoundingBoxInShipCoordinates)
            if (BugFixUtil.isCollisionBoxTooBig(entityBoundingBoxInShipCoordinates.toMinecraft())) {
                // Box too large, skip it
                continue
            }
            if (!mayShipIntersectLocalAabb(shipObject, entityBoundingBoxInShipCoordinates)) {
                continue
            }
            val entityPolyInShipCoordinates: VsiConvexPolygonc = collider.createPolygonFromAABB(
                entityBoxWithMovementJoml,
                shipTransform.toModel
            )
            //todo: brain tired
        }
        return collidingPolygons
    }
}
