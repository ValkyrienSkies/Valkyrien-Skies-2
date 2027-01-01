package org.valkyrienskies.mod.common

import com.llamalad7.mixinextras.injector.wrapoperation.Operation
import net.minecraft.util.Mth
import org.valkyrienskies.mod.common.util.DoubleTransformWarnings
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.util.ShipShadows
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider
import net.minecraft.client.Minecraft
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.core.BlockPos
import net.minecraft.core.Position
import net.minecraft.core.SectionPos
import net.minecraft.core.Vec3i
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerChunkCache
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.thread.BlockableEventLoop
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockAndTintGetter
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.GlobalPalette
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.Vector3ic
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBic
import org.joml.primitives.Intersectiond
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.LoadedShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.util.functions.DoubleTernaryConsumer
import org.valkyrienskies.core.api.world.LevelYRange
import org.valkyrienskies.core.api.world.connectivity.ConnectionStatus
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.internal.world.VsiPlayer
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.core.internal.world.VsiShipWorld
import org.valkyrienskies.core.internal.world.chunks.VsiTerrainUpdate
import org.valkyrienskies.core.util.expand
import org.valkyrienskies.core.util.intersectsAABB
import org.valkyrienskies.mod.common.ValkyrienSkiesMod.ASSEMBLE_BLACKLIST
import org.valkyrienskies.mod.common.entity.ShipMountedToData
import org.valkyrienskies.mod.common.entity.ShipMountedToDataProvider
import org.valkyrienskies.mod.common.fluid.FractionalFluidSources
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames
import org.valkyrienskies.mod.common.util.DimensionIdProvider
import org.valkyrienskies.mod.common.util.EntityDragger.serversidePosition
import org.valkyrienskies.mod.common.util.ClippedShipBox
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils
import org.valkyrienskies.mod.common.util.ShipCollisionQuery
import org.valkyrienskies.mod.common.util.MinecraftPlayer
import org.valkyrienskies.mod.common.util.set
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toJOMLD
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.common.util.WorldMountOffset
import org.valkyrienskies.mod.mixin.accessors.resource.ResourceKeyAccessor
import org.valkyrienskies.mod.mixin.accessors.world.level.chunk.PalettedContainerAccessor
import org.valkyrienskies.mod.mixinducks.world.entity.PlayerDuck
import java.util.function.Consumer

val vsCore get() = ValkyrienSkiesMod.vsCore

val Level?.shipWorldNullable: VsiShipWorld?
    get() = when {
        this == null -> null
        this is ServerLevel -> server.shipObjectWorld
        this.isClientSide && this is ClientLevel -> this.shipObjectWorld
        else -> null
    }

val Level?.shipObjectWorld
    get() = shipWorldNullable ?: vsCore.dummyShipWorldClient

val Level?.allShips get() = this.shipObjectWorld.allShips
val Level?.unloadedShips get() = this.shipObjectWorld.unloadedShips
val Level?.allBodies get() = this.shipObjectWorld.allBodies

val MinecraftServer.shipObjectWorld: VsiServerShipWorld
    get() = (this as IShipObjectWorldServerProvider).shipObjectWorld ?: vsCore.dummyShipWorldServer
val MinecraftServer.vsPipeline get() = (this as IShipObjectWorldServerProvider).vsPipeline!!

val ServerLevel?.shipObjectWorld: VsiServerShipWorld
    get() = this?.server?.shipObjectWorld ?: vsCore.dummyShipWorldServer

fun getServerShipObjectWorld(level: ServerLevel?): VsiServerShipWorld = level.shipObjectWorld

val Level.dimensionId: DimensionId
    get() {
        this as DimensionIdProvider
        return dimensionId
    }

private val levelResourceKeyMap: MutableMap<DimensionId, ResourceKey<Level>> = HashMap()

fun getResourceKey(dimensionId: DimensionId): ResourceKey<Level> {
    val cached = levelResourceKeyMap[dimensionId]
    if (cached == null) {
        val (registryNamespace, registryName, namespace, name) = dimensionId.split(":")
        val toReturn: ResourceKey<Level> = ResourceKeyAccessor.callCreate(
            ResourceLocation(registryNamespace, registryName), ResourceLocation(namespace, name)
        )
        levelResourceKeyMap[dimensionId] = toReturn
        return toReturn
    }
    return cached
}

fun MinecraftServer.executeIf(condition: () -> Boolean, toExecute: Runnable) {
    val registeredAtTick = this.tickCount
    vsCore.tickEndEvent.on { ev, handler ->
        if (ev.world == this.shipObjectWorld) {
            if (condition()) {
                toExecute.run()
                handler.unregister()
            } else if (this.tickCount - registeredAtTick > 600) {
                // Safety timeout: if the condition hasn't been met after 600 ticks (30 seconds),
                // execute anyway and unregister. This prevents executeIf callbacks from accumulating
                // forever and potentially blocking server shutdown.
                org.slf4j.LoggerFactory.getLogger("VS2").info(" executeIf timed out after 600 ticks — forcing execution")
                toExecute.run()
                handler.unregister()
            }
        }
    }
}

val Level.yRange get() = LevelYRange(minBuildHeight, maxBuildHeight - 1)

fun Level.isTickingChunk(pos: ChunkPos) = isTickingChunk(pos.x, pos.z)
fun Level.isTickingChunk(chunkX: Int, chunkZ: Int) =
    (chunkSource as ServerChunkCache).isPositionTicking(ChunkPos.asLong(chunkX, chunkZ))

/**
 * Check if a chunk is loaded enough for non-ticking VS2 work.
 *
 * This is for flows such as ship assembly and terrain copies that only need direct chunk access.
 * It is not a substitute for [isTickingChunk] when gameplay needs random, block, or entity ticks.
 *
 * Shipyard chunks loaded through [org.valkyrienskies.mod.common.world.VSTicketType.SHIP_CHUNK]
 * only reach FULL status, so they won't pass [isPositionTicking]. For those chunks we accept a
 * non-null [ServerChunkCache.getChunkNow].
 */
fun Level.isChunkLoadedForVS(pos: ChunkPos): Boolean {
    if (VS2ChunkAllocator.isChunkInShipyardCompanion(pos.x, pos.z)) {
        return (chunkSource as ServerChunkCache).getChunkNow(pos.x, pos.z) != null
    }
    return isTickingChunk(pos)
}

fun MinecraftServer.getLevelFromDimensionId(dimensionId: DimensionId): ServerLevel? {
    return getLevel(getResourceKey(dimensionId))
}

val Minecraft.shipObjectWorld
    get() = (this as IShipObjectWorldClientProvider).shipObjectWorld ?: vsCore.dummyShipWorldClient
val ClientLevel?.shipObjectWorld get() = Minecraft.getInstance().shipObjectWorld

val VsiPlayer.mcPlayer: Player get() = (this as MinecraftPlayer).playerEntityReference.get()!!

val Player.playerWrapper get() = (this as PlayerDuck).vs_getPlayer()

/**
 * Like [Entity.squaredDistanceTo] except the destination is transformed into world coordinates if it is a ship
 */
fun Entity.squaredDistanceToInclShips(x: Double, y: Double, z: Double): Double {
    val level = level()
    if (vehicle == null && level.allShips.isEmpty()) {
        return serversidePosition().distanceToSqr(x, y, z)
    }
    val pos = getShipMountedToData(this)?.mountPosInShip?.toMinecraft() ?: serversidePosition()
    return level.squaredDistanceBetweenInclShips(x, y, z, pos.x, pos.y, pos.z)
}

/**
 * Meant to be used with @WrapOperation to replace distance checks in a compatible way
 */
fun Level?.squaredDistanceBetweenInclShips(
    v1: Vec3,
    v2: Vec3,
    originalDistance: Operation<Double>?
): Double {
    if (originalDistance == null) {
        return squaredDistanceBetweenInclShips(v1.x, v1.y, v1.z, v2.x, v2.y, v2.z) // fast path
    }

    val inWorldV1 = toWorldCoordinates(v1)
    val inWorldV2 = toWorldCoordinates(v2)

    return originalDistance.call(inWorldV1, inWorldV2)
}

/**
 * Calculates the squared distance between to points.
 * x1/y1/z1 are transformed into world coordinates if they are on a ship
 */
fun Level?.squaredDistanceBetweenInclShips(
    x1: Double,
    y1: Double,
    z1: Double,
    x2: Double,
    y2: Double,
    z2: Double
): Double {
    var inWorldX1 = x1
    var inWorldY1 = y1
    var inWorldZ1 = z1
    var inWorldX2 = x2
    var inWorldY2 = y2
    var inWorldZ2 = z2

    // Do this transform manually to avoid allocation
    this.getShipManagingPos(x1.toInt() shr 4, z1.toInt() shr 4)?.shipToWorld?.let { m ->
        inWorldX1 = m.m00() * x1 + m.m10() * y1 + m.m20() * z1 + m.m30()
        inWorldY1 = m.m01() * x1 + m.m11() * y1 + m.m21() * z1 + m.m31()
        inWorldZ1 = m.m02() * x1 + m.m12() * y1 + m.m22() * z1 + m.m32()
    }
    this.getShipManagingPos(x2.toInt() shr 4, z2.toInt() shr 4)?.shipToWorld?.let { m ->
        inWorldX2 = m.m00() * x2 + m.m10() * y2 + m.m20() * z2 + m.m30()
        inWorldY2 = m.m01() * x2 + m.m11() * y2 + m.m21() * z2 + m.m31()
        inWorldZ2 = m.m02() * x2 + m.m12() * y2 + m.m22() * z2 + m.m32()
    }

    val dx = inWorldX2 - inWorldX1
    val dy = inWorldY2 - inWorldY1
    val dz = inWorldZ2 - inWorldZ1

    return dx * dx + dy * dy + dz * dz
}

internal fun retainedUsePiece(pieces: List<ShipPhysicalPiece>, hit: Vec3, eye: Vec3, cell: BlockPos? = null): ShipPhysicalPiece? {
    var nearest: ShipPhysicalPiece? = null
    var best = Double.POSITIVE_INFINITY
    val world = Vector3d()
    for (piece in pieces) {
        piece.shipToWorld.transformPosition(hit.x, hit.y, hit.z, world)
        var onSeam = false
        var retained = true
        for (plane in piece.clippingPlanes) {
            val side = plane.x() * world.x + plane.y() * world.y + plane.z() * world.z + plane.w()
            if (side < -1e-6) {
                retained = false
                break
            }
            if (side <= 1e-6) onSeam = true
        }
        if (!retained) continue
        if (onSeam && cell != null) {
            val bounds = AABBd(cell.x.toDouble(), cell.y.toDouble(), cell.z.toDouble(), cell.x + 1.0, cell.y + 1.0, cell.z + 1.0)
            if (ClippedShipBox.classify(bounds, piece) == ClippedShipBox.Location.REMOVED) continue
        }
        val distance = world.distanceSquared(eye.x, eye.y, eye.z)
        if (distance < best) {
            best = distance
            nearest = piece
        }
    }
    return nearest
}

fun Level.squaredDistanceToUseHit(hit: BlockHitResult, observer: Vec3): Double {
    val ship = getShipManagingPos(hit.blockPos) ?: return observer.distanceToSqr(hit.blockPos.center)
    val eye = toWorldCoordinates(observer)
    val pieces = allShips.getSplitPieces(ship.id)
    if (pieces.isEmpty()) return squaredDistanceToCell(ship.shipToWorld, ship.worldToShip, hit.blockPos, eye)
    val piece = retainedUsePiece(pieces, hit.location, eye, hit.blockPos) ?: return Double.POSITIVE_INFINITY
    return piece.squaredDistanceToCell(hit.blockPos, eye)
}

private fun squaredDistanceToCell(shipToWorld: Matrix4dc, worldToShip: Matrix4dc, pos: BlockPos, eye: Vec3): Double {
    val point = worldToShip.transformPosition(eye.x, eye.y, eye.z, Vector3d())
    point.x = point.x.coerceIn(pos.x.toDouble(), pos.x + 1.0)
    point.y = point.y.coerceIn(pos.y.toDouble(), pos.y + 1.0)
    point.z = point.z.coerceIn(pos.z.toDouble(), pos.z + 1.0)
    return shipToWorld.transformPosition(point).distanceSquared(eye.x, eye.y, eye.z)
}

private fun ShipPhysicalPiece.squaredDistanceToCell(pos: BlockPos, eye: Vec3): Double {
    val bounds = AABB(pos).toJOML()
    return when (ClippedShipBox.classify(bounds, this)) {
        ClippedShipBox.Location.REMOVED -> Double.POSITIVE_INFINITY
        ClippedShipBox.Location.RETAINED -> squaredDistanceToCell(shipToWorld, worldToShip, pos, eye)
        ClippedShipBox.Location.CUT -> ClippedShipBox.clip(bounds, this)?.squaredDistanceTo(eye.toJOML())
            ?: Double.POSITIVE_INFINITY
    }
}

fun Level.squaredDistanceToPhysicalBlock(pos: BlockPos, observer: Vec3): Double {
    val eye = toWorldCoordinates(observer)
    val ship = getShipManagingPos(pos) ?: return eye.distanceToSqr(pos.center)
    val pieces = allShips.getSplitPieces(ship.id)
    if (pieces.isEmpty()) return squaredDistanceToCell(ship.shipToWorld, ship.worldToShip, pos, eye)
    return pieces.minOf { it.squaredDistanceToCell(pos, eye) }
}

internal fun collisionBottomInBlockSpace(entity: Entity?, pos: BlockPos, bottom: Double): Double {
    if (entity == null) return bottom
    val level = entity.level()
    val ship = level.getShipManagingPos(pos) ?: return bottom
    if (level.isBlockInShipyard(entity.blockPosition())) return bottom
    val piece = level.allShips.getSplitPieces(ship.id).minByOrNull { it.squaredDistanceToCell(pos, entity.position()) }
    val bounds = entity.boundingBox.toJOML()
    bounds.translate(0.0, bottom - bounds.minY, 0.0)
    val info = (entity as? IEntityDraggingInformationProvider)?.draggingInformation
    val previous = info?.dragStartTransform?.takeIf { info.lastShipStoodOn == ship.id && info.supportPiece === piece }
    val transform = previous ?: piece?.worldToShip ?: ship.worldToShip
    if (transform.m01() == 0.0 && transform.m21() == 0.0) return bounds.transform(transform).minY
    val local = bounds.transform(transform, AABBd())
    if (local.minX >= pos.x && local.maxX <= pos.x + 1.0 && local.minZ >= pos.z && local.maxZ <= pos.z + 1.0
    ) return local.minY
    val bottomOverBlock = ShipCollisionQuery.bottomOverBlock(transform, bounds, pos.x, pos.z)
    return if (bottomOverBlock.isFinite()) bottomOverBlock else local.minY
}

private fun getShipObjectManagingPosImpl(world: Level?, chunkX: Int, chunkZ: Int): LoadedShip? {
    // Perf: resolve the shipObjectWorld + dimensionId extension getters once. This is one of the
    // hottest VS calls on the server/render threads; the old body invoked `world.shipObjectWorld`
    // three times and `world.dimensionId` twice per call (each is a non-trivial instanceof/cast
    // dispatch). Behavior is identical.
    if (world == null) return null
    val sow = world.shipObjectWorld
    val dim = world.dimensionId
    if (!sow.isChunkInShipyard(chunkX, chunkZ, dim)) return null
    val ship = sow.allShips.getByChunkPos(chunkX, chunkZ, dim) ?: return null
    return sow.loadedShips.getById(ship.id)
}

/**
 * Get all ships intersecting an AABB in world-space, then call [cb] with the AABB itself,
 * followed by the AABB in the ship-space of the intersecting ships.
 */
fun Level.transformFromWorldToNearbyShipsAndWorld(aabb: AABB, cb: Consumer<AABB>) {
    val tmpAABB = AABBd()
    cb.accept(aabb)
    getShipsIntersecting(aabb).forEach { ship ->
        tmpAABB.set(aabb).transform(ship.worldToShip)
        if (EntityShipCollisionUtils.mayShipIntersectLocalAabb(ship, tmpAABB)) {
            cb.accept(tmpAABB.toMinecraft())
        }
    }
}

/**
 * Same as [transformFromWorldToNearbyShipsAndWorld] but does not call [cb] with the original [aabb].
 *
 * Not sure if this is actually useful, but our MixinEntity for water-flowing on ships seems to need it.
 */
fun Level.transformFromWorldToNearbyShips(aabb: AABB, cb: Consumer<AABB>) {
    val tmpAABB = AABBd()
    //cb.accept(aabb)
    getShipsIntersecting(aabb).forEach { ship ->
        tmpAABB.set(aabb).transform(ship.worldToShip)
        if (EntityShipCollisionUtils.mayShipIntersectLocalAabb(ship, tmpAABB)) {
            cb.accept(tmpAABB.toMinecraft())
        }
    }
}

fun Level?.transformToNearbyShipsAndWorld(x: Double, y: Double, z: Double, aabbRadius: Double): List<Vector3d> {
    val list = mutableListOf<Vector3d>()

    this?.transformToNearbyShipsAndWorld(x, y, z, aabbRadius) { x, y, z -> list.add(Vector3d(x, y, z)) }

    return list
}

fun Level?.transformToNearbyShipsAndWorld(
    x: Double, y: Double, z: Double, aabbRadius: Double, cb: DoubleTernaryConsumer
) {
    this?.transformToNearbyShipsAndWorld(x, y, z, aabbRadius, cb::accept)
}

inline fun Level.transformToNearbyShipsAndWorld(
    x: Double, y: Double, z: Double, aabbRadius: Double, cb: (Double, Double, Double) -> Unit
) {
    val currentShip = getShipManagingPos(x, y, z)
    val aabb = AABBd(x, y, z, x, y, z).expand(aabbRadius)

    val posInWorld = Vector3d(x, y, z)
    val temp0 = Vector3d()

    if (currentShip != null) {
        val shipToWorld = currentShip.shipToWorld
        shipToWorld.transformPosition(posInWorld)
        aabb.transform(shipToWorld)

        cb(posInWorld.x(), posInWorld.y(), posInWorld.z())
    }

    for (nearbyShip in getShipsIntersecting(aabb)) {
        if (nearbyShip.id == currentShip?.id) continue
        val posInShip = nearbyShip.worldToShip.transformPosition(posInWorld, temp0)
        cb(posInShip.x(), posInShip.y(), posInShip.z())
    }
}

// Level
fun Level.isChunkInShipyard(chunkX: Int, chunkZ: Int) =
    shipObjectWorld.isChunkInShipyard(chunkX, chunkZ, dimensionId)

fun Level.isBlockInShipyard(blockX: Int, blockY: Int, blockZ: Int) =
    shipObjectWorld.isBlockInShipyard(blockX, blockY, blockZ, dimensionId)

fun Level.isBlockInShipyard(pos: BlockPos) = isBlockInShipyard(pos.x, pos.y, pos.z)

fun Level.isBlockInShipyard(pos: Vec3) = isBlockInShipyard(pos.x.toInt(), pos.y.toInt(), pos.z.toInt())

fun Level.isBlockInShipyard(x: Double, y: Double, z: Double) =
    isBlockInShipyard(x.toInt(), y.toInt(), z.toInt())

fun Level?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ)

fun Level?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

fun Level?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun Level?.getLoadedShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun Level?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkX, chunkZ)"))
fun Level?.getShipObjectManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(blockPos)"))
fun Level?.getShipObjectManagingPos(blockPos: Vec3i) =
    getShipObjectManagingPos(blockPos.x shr 4, blockPos.z shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(pos)"))
fun Level?.getShipObjectManagingPos(pos: Vector3dc) =
    getShipObjectManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(posX, posY, posZ)"))
fun Level?.getShipObjectManagingPos(posX: Double, posY: Double, posZ: Double) =
    getShipObjectManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkPos)"))
fun Level?.getShipObjectManagingPos(chunkPos: ChunkPos) =
    getShipObjectManagingPos(chunkPos.x, chunkPos.z)

// ClientLevel
fun ClientLevel?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ) as ClientShip?

fun ClientLevel?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

fun ClientLevel?.getLoadedShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun ClientLevel?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun ClientLevel?.getLoadedShipManagingPos(pos: Position) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun ClientLevel?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkX, chunkZ)"))
fun ClientLevel?.getShipObjectManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ) as ClientShip?
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(blockPos)"))
fun ClientLevel?.getShipObjectManagingPos(blockPos: Vec3i) =
    getShipObjectManagingPos(blockPos.x shr 4, blockPos.z shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(pos)"))
fun ClientLevel?.getShipObjectManagingPos(posX: Double, posY: Double, posZ: Double) =
    getShipObjectManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(pos)"))
fun ClientLevel?.getShipObjectManagingPos(pos: Vector3dc) =
    getShipObjectManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkPos)"))
fun ClientLevel?.getShipObjectManagingPos(pos: Position) =
    getShipObjectManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkPos)"))
fun ClientLevel?.getShipObjectManagingPos(chunkPos: ChunkPos) =
    getShipObjectManagingPos(chunkPos.x, chunkPos.z)

// ServerWorld
fun ServerLevel?.getLoadedServerShipManagingPos(chunkX: Int, chunkZ: Int) =
    getLoadedShipManagingPos(chunkX, chunkZ)

fun ServerLevel?.getLoadedServerShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos)

fun ServerLevel?.getLoadedServerShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos)

fun ServerLevel?.getLoadedServerShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getLoadedShipManagingPos(posX, posY, posZ)

fun ServerLevel?.getLoadedServerShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos)

fun ServerLevel?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ) as LoadedServerShip?

fun ServerLevel?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

fun ServerLevel?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

fun ServerLevel?.getLoadedShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun ServerLevel?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(chunkX, chunkZ)"))
fun ServerLevel?.getShipObjectManagingPos(chunkX: Int, chunkZ: Int) =
    getShipObjectManagingPosImpl(this, chunkX, chunkZ) as LoadedServerShip?
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(blockPos)"))
fun ServerLevel?.getShipObjectManagingPos(blockPos: Vec3i) =
    getShipObjectManagingPos(blockPos.x shr 4, blockPos.z shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(pos)"))
fun ServerLevel?.getShipObjectManagingPos(chunkPos: ChunkPos) =
    getShipObjectManagingPos(chunkPos.x, chunkPos.z)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(posX, posY, posZ)"))
fun ServerLevel?.getShipObjectManagingPos(posX: Double, posY: Double, posZ: Double) =
    getShipObjectManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)
@Deprecated("Use getLoadedShipManagingPos instead", ReplaceWith("getLoadedShipManagingPos(pos)"))
fun ServerLevel?.getShipObjectManagingPos(pos: Vector3dc) =
    getShipObjectManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

private fun getShipManagingPosImpl(world: Level?, x: Int, z: Int): Ship? {
    // Perf: resolve shipObjectWorld + dimensionId once. The old body went through
    // `world.isChunkInShipyard(x, z)` (which itself reads shipObjectWorld + dimensionId) and then
    // read both extension getters AGAIN for getByChunkPos. This is among the most frequently called
    // functions in the whole mod (collision, drag, spawning, rendering all funnel through it), so
    // halving the per-call getter dispatch is worthwhile. Behavior is identical.
    if (world == null) return null
    val sow = world.shipObjectWorld
    val dim = world.dimensionId
    return if (sow.isChunkInShipyard(x, z, dim)) {
        sow.allShips.getByChunkPos(x, z, dim)
    } else {
        null
    }
}

fun ClientLevel?.transformRenderAABBToWorld(aabb: AABB): AABB {
    val ship = getLoadedShipManagingPos(aabb.minX, aabb.minY, aabb.minZ) ?: return aabb
    if (getLoadedShipManagingPos(aabb.maxX, aabb.maxY, aabb.maxZ)?.id != ship.id) return aabb
    return aabb.toJOML().transform(ship.renderTransform.shipToWorld).toMinecraft()
}

fun ClientLevel?.transformRenderAABBToWorld(pos: Position, aabb: AABB): AABB {
    val ship = getLoadedShipManagingPos(pos)
    if (ship != null) {
        return aabb.toJOML().transform(ship.renderTransform.shipToWorldMatrix).toMinecraft()
    }
    return aabb
}

fun Entity?.getShipManaging(): Ship? = this?.let { this.level().getShipManagingPos(this.position()) }

/**
 * Returns the ship the entity is currently being dragged by (per [EntityDraggingInformation]),
 * i.e. the ship the entity is physically standing on or has stood on within the last
 * [EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES] ticks. Differs from [getShipManaging]
 * (chunk-claim ownership) — this answers "which ship is this mob actually on?" using the
 * dragger attribution rather than worldAABB containment, so a mob in midair below a flying
 * ship correctly returns null instead of being misattributed to the ship overhead.
 */
fun Entity?.getEnclosingShip(): Ship? {
    if (this !is IEntityDraggingInformationProvider) return null
    val info = this.draggingInformation
    if (!info.isEntityBeingDraggedByAShip()) return null
    val shipId = info.lastShipStoodOn ?: return null
    return level().shipObjectWorld?.loadedShips?.getById(shipId)
}

/** Result of [getShipBlockStoodOn]: the ship the entity is standing on plus the shipyard cell of the supporting block. */
data class ShipBlock(@JvmField val ship: Ship, @JvmField val shipLocalBlockPos: BlockPos)

/**
 * Geometric "is the entity standing on a ship, and on which shipyard cell?" check. For each ship whose
 * AABB intersects a 1-cube around the entity's foot, project the foot through `worldToShip` and check
 * whether the resulting shipyard cell has an actual non-air block (or, for fence/slab edge cases, the
 * cell one below). Returns the first matching ship + cell.
 *
 * [probeDepth] controls how far below the entity's foot to probe. Use a tight value (e.g. 0.2) for
 * spawn-time attribution where the entity is firmly on the surface; use a permissive value (e.g. 0.5)
 * for pathfinding start anchoring where physics jitter / mid-jump should still resolve to the ship.
 *
 * Strictly tighter than worldAABB containment because it confirms an actual ship block at the foot
 * rather than just AABB overlap (a sparse ship's worldAABB encloses huge empty volume). Mirrors the
 * algorithm used by `MixinEntity.getPosStandingOnFromShips` for the dragger's per-tick detection.
 */
fun Entity?.getShipBlockStoodOn(probeDepth: Double): ShipBlock? {
    if (this == null) return null
    val level = level()
    val foot = Vector3d(this.x, this.boundingBox.minY - probeDepth, this.z)
    val probe = AABBd(foot.x - 0.5, foot.y - 0.5, foot.z - 0.5, foot.x + 0.5, foot.y + 0.5, foot.z + 0.5)
    for (ship in level.getShipsIntersecting(probe)) {
        val w2s = ship.transform.worldToShip
        val local = w2s.transformPosition(foot, Vector3d())
        val centerPos = BlockPos.containing(local.x, local.y, local.z)
        if (!level.getBlockState(centerPos).isAir) return ShipBlock(ship, centerPos)
        // One cell below for fence/slab edge cases at the foot center.
        val belowLocal = w2s.transformPosition(Vector3d(foot.x, foot.y - 1.0, foot.z))
        val belowPos = BlockPos.containing(belowLocal.x, belowLocal.y, belowLocal.z)
        if (!level.getBlockState(belowPos).isAir) return ShipBlock(ship, belowPos)

        val halfW = this.boundingBox.xsize / 2.0
        val halfD = this.boundingBox.zsize / 2.0
        if (halfW <= 0.5 && halfD <= 0.5) continue

        val centerLong = centerPos.asLong()
        val cornerScratch = Vector3d()
        val cornerXs = doubleArrayOf(this.x - halfW, this.x + halfW, this.x - halfW, this.x + halfW)
        val cornerZs = doubleArrayOf(this.z - halfD, this.z - halfD, this.z + halfD, this.z + halfD)
        var lastSeen = centerLong
        for (i in 0 until 4) {
            cornerScratch.set(cornerXs[i], foot.y, cornerZs[i])
            w2s.transformPosition(cornerScratch)
            val cornerPos = BlockPos.containing(cornerScratch.x, cornerScratch.y, cornerScratch.z)
            val cornerLong = cornerPos.asLong()
            if (cornerLong == centerLong || cornerLong == lastSeen) continue
            lastSeen = cornerLong
            if (!level.getBlockState(cornerPos).isAir) return ShipBlock(ship, cornerPos)
        }
    }
    return null
}

/**
 * [getShipBlockStoodOn] with a tight 0.2-block probe depth, returning just the ship. Use at
 * finalizeSpawn / mob-spawn time, before the dragger system has populated `lastShipStoodOn`.
 */
fun Entity?.getShipStoodOn(): Ship? = getShipBlockStoodOn(0.2)?.ship

/** Entity's `blockPosition()` projected into its enclosing ship, else world `blockPosition()`. */
@JvmStatic
fun shipMountedSpawnSeedPos(entity: Entity): BlockPos {
    val ship = entity.getShipStoodOn() ?: return entity.blockPosition()
    val local = ship.transform.worldToShip.transformPosition(entity.x, entity.y, entity.z, Vector3d())
    return BlockPos.containing(local.x, local.y, local.z)
}

/** A shipyard `BlockPos`'s Y projected to its world-rendered Y, else `original`. */
@JvmStatic
fun shipProjectedWorldY(level: LevelAccessor, pos: BlockPos, original: Int): Int {
    if (level !is ServerLevel) return original
    val ship = level.getShipManagingPos(pos) ?: return original
    val rendered = ship.transform.shipToWorld.transformPosition(
        pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d()
    )
    return Math.floor(rendered.y).toInt()
}

/**
 * Vanilla `max(blockLight, skyLight - skyDarken)` re-evaluated with the sky component as
 * `min(shipSky, worldSky)` so a ship under a world ceiling reads dim. `original` returned
 * when not on a ship.
 */
@JvmStatic
fun shipAwareCombinedBrightness(getter: BlockAndTintGetter, pos: BlockPos, skyDarken: Int, original: Int): Int {
    if (getter !is ServerLevel || getter.allShips.isEmpty()) return original
    val ship = getter.getShipManagingPos(pos)
    if (ship == null && !VSGameConfig.SERVER.ShipInteractions.shipShadows) return original
    var sky = getter.getBrightness(LightLayer.SKY, pos)
    var block = getter.getBrightness(LightLayer.BLOCK, pos)
    if (ship != null) {
        val rendered = ship.shipToWorld.transformPosition(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d())
        val worldPos = BlockPos.containing(rendered.x, rendered.y, rendered.z)
        sky = minOf(sky, getter.getBrightness(LightLayer.SKY, worldPos))
        block = maxOf(block, getter.getBrightness(LightLayer.BLOCK, worldPos))
    }
    return maxOf(block, ShipShadows.skyBrightness(getter, pos, sky) - skyDarken)
}

/** Include world block light at a ship's position. */
@JvmStatic
fun shipAwareBlockBrightness(getter: BlockAndTintGetter, pos: BlockPos, original: Int): Int {
    if (getter !is ServerLevel || getter.allShips.isEmpty()) return original
    val ship = getter.getShipManagingPos(pos) ?: return original
    val world = ship.shipToWorld.transformPosition(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d())
    return Math.max(original, getter.getBrightness(LightLayer.BLOCK, BlockPos.containing(world.x, world.y, world.z)))
}

/** Sky-only counterpart to [shipAwareCombinedBrightness] — returns `min(original, worldSky)`. */
@JvmStatic
fun shipAwareSkyBrightness(getter: BlockAndTintGetter, pos: BlockPos, original: Int): Int {
    if (getter !is ServerLevel || getter.allShips.isEmpty()) return original
    val ship = getter.getShipManagingPos(pos)
    if (ship == null) return ShipShadows.skyBrightness(getter, pos, original)
    val rendered = ship.transform.shipToWorld.transformPosition(
        pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d()
    )
    val worldSky = getter.getBrightness(LightLayer.SKY,
        BlockPos.containing(rendered.x, rendered.y, rendered.z))
    return ShipShadows.skyBrightness(getter, pos, Math.min(original, worldSky))
}

/** Vanilla `canSeeSky` projected to the ship's world pos, plus a heightmap-including-ships
 *  check so other ships above also block the sky view. */
@JvmStatic
fun shipAwareCanSeeSky(level: Level, pos: BlockPos): Boolean {
    val ship = level.getShipManagingPos(pos)
    val worldPos = if (ship != null) {
        val world = ship.transform.shipToWorld.transformPosition(
            pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d()
        )
        BlockPos.containing(world.x, world.y, world.z)
    } else pos
    if (!level.canSeeSky(worldPos)) return false
    val heightInclShips = CompatUtil.getWorldHeightmapPosIncludingShips(
        level, Heightmap.Types.MOTION_BLOCKING, worldPos
    )
    return worldPos.y + 1 >= heightInclShips.y
}

/**
 * `Entity.getLightLevelDependentMagicValue()` re-computed against `min(shipSky, worldSky)`
 * and `max(shipBlock, worldBlock)` so AI gates that read it see the entity's actual local
 * lighting on the ship. Null when not on a ship — caller falls back to vanilla.
 */
@JvmStatic
fun shipAwareEntityLightLevelDependentMagicValue(entity: Entity): Float? {
    val level = entity.level()
    if (level !is ServerLevel) return null
    val ship = entity.getEnclosingShip() ?: return null
    val worldPos = BlockPos.containing(entity.x, entity.eyeY, entity.z)
    val shipyard = ship.transform.worldToShip.transformPosition(
        entity.x, entity.eyeY, entity.z, Vector3d()
    )
    val shipyardPos = BlockPos.containing(shipyard.x, shipyard.y, shipyard.z)
    val shipSky = level.getBrightness(LightLayer.SKY, shipyardPos)
    val worldSky = ShipShadows.skyBrightness(level, shipyardPos,
        level.getBrightness(LightLayer.SKY, worldPos))
    val effectiveSky = Math.max(0, Math.min(shipSky, worldSky) - level.skyDarken)
    val shipBlock = level.getBrightness(LightLayer.BLOCK, shipyardPos)
    val worldBlock = level.getBrightness(LightLayer.BLOCK, worldPos)
    val rawBrightness = Math.max(effectiveSky, Math.max(shipBlock, worldBlock))
    val brightness = rawBrightness / 15.0f
    val scaled = brightness / (4.0f - 3.0f * brightness)
    val ambient = level.dimensionType().ambientLight()
    return scaled + ambient * (1.0f - scaled)
}

// Level
fun Level?.getShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipManagingPosImpl(this, chunkX, chunkZ)

fun Level?.getShipManagingPos(blockPos: BlockPos) =
    getShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

fun Level?.getShipManagingPos(pos: Position) =
    getShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun Level?.getShipManagingPos(pos: Vector3dc) =
    getShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun Level?.getShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun Level?.getShipManagingPos(posX: Float, posY: Float, posZ: Float) =
    getShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun Level?.getShipManagingPos(chunkPos: ChunkPos) =
    getShipManagingPos(chunkPos.x, chunkPos.z)

// ServerLevel
fun ServerLevel?.getShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipManagingPosImpl(this, chunkX, chunkZ) as ServerShip?

fun ServerLevel?.getShipManagingPos(blockPos: BlockPos) =
    getShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

fun ServerLevel?.getShipManagingPos(pos: Vector3dc) =
    getShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

fun ServerLevel?.getShipManagingPos(posX: Double, posY: Double, posZ: Double) =
    getShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

fun ServerLevel?.getShipManagingPos(chunkPos: ChunkPos) =
    getShipManagingPos(chunkPos.x, chunkPos.z)

/** Whether the point's chunk is in the shipyard. */
fun isPointInShipyard(x: Double, z: Double): Boolean = vsCore.isChunkInShipyard(Mth.floor(x) shr 4, Mth.floor(z) shr 4)

// VS's transform helpers leave a point already in the target space alone, and warn.
internal fun alreadyInWorld(x: Double, y: Double, z: Double): Boolean =
    (!isPointInShipyard(x, z)).also { if (it) DoubleTransformWarnings.warn(true, x, y, z) }

internal fun alreadyInShipyard(x: Double, y: Double, z: Double): Boolean =
    isPointInShipyard(x, z).also { if (it) DoubleTransformWarnings.warn(false, x, y, z) }

fun Ship.toWorldCoordinates(pos: BlockPos): Vector3d =
    if (alreadyInWorld(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())) pos.toJOMLD() else shipToWorld.transformPosition(pos.toJOMLD())

fun Ship.toWorldCoordinates(pos: Vec3): Vec3 =
    if (alreadyInWorld(pos.x, pos.y, pos.z)) pos else shipToWorld.transformPosition(pos.toJOML()).toMinecraft()

fun Level?.toWorldCoordinates(pos: BlockPos): Vec3 {
    return this?.getShipManagingPos(pos)?.toWorldCoordinates(pos)?.toMinecraft() ?: pos.toJOMLD().toMinecraft()
}

fun Level?.toWorldCoordinates(pos: Vec3): Vec3 {
    return this?.getShipManagingPos(pos)?.toWorldCoordinates(pos) ?: pos
}

fun ClientLevel?.toShipRenderCoordinates(shipPos: Vec3, pos: Vec3): Vec3 =
    if (alreadyInShipyard(pos.x, pos.y, pos.z)) pos else this?.getLoadedShipManagingPos(shipPos)
        ?.renderTransform
        ?.worldToShip
        ?.transformPosition(pos.toJOML())
        ?.toMinecraft() ?: pos

fun ClientLevel?.toWorldRenderCoordinates(pos: Vec3): Vec3 =
    getLoadedShipManagingPos(pos)?.renderTransform?.shipToWorld?.transformPosition(pos.toJOML())?.toMinecraft() ?: pos

fun ClientLevel.getRenderShipsIntersecting(bounds: AABBdc): List<ClientShip> {
    val world = shipObjectWorld
    val dimension = dimensionId
    val canonical = world.getRenderShipsIntersecting(bounds, dimension)
    val split = world.allShips.getSplitShipIds()
    if (split.isEmpty()) return canonical
    val result = canonical.filterTo(ArrayList()) { it.id !in split }
    for (id in split) {
        val visible = world.allShips.getSplitPieces(id).any {
            it.dimensionId == dimension && ShipPieceRenderFrames.rendered(it).worldBounds.intersectsAABB(bounds)
        }
        if (visible) world.loadedShips.getById(id)?.let(result::add)
    }
    return result
}

fun Level?.toWorldCoordinates(pos: Vector3d): Vector3d {
    return this?.getShipManagingPos(pos)?.shipToWorld?.transformPosition(pos) ?: pos
}

@JvmOverloads
fun Level?.toWorldCoordinates(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(x, y, z)?.toWorldCoordinates(x, y, z) ?: dest.set(x, y, z)

@JvmOverloads
fun Ship.toWorldCoordinates(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    if (alreadyInWorld(x, y, z)) dest.set(x, y, z) else transform.shipToWorld.transformPosition(dest.set(x, y, z))

@JvmOverloads
fun LevelChunkSection.toDenseVoxelUpdate(chunkPos: Vector3ic, level: Level? = null): VsiTerrainUpdate {
    val sources = (level as? ServerLevel)?.let(FractionalFluidSources::forLevel)?.takeIf {
        it.size != 0 && it.hasChunk(level!!.dimensionId, chunkPos.x(), chunkPos.y(), chunkPos.z())
    }
    if (sources == null) return toDenseVoxelUpdateWithoutSourceAmounts(chunkPos)
    val update = vsCore.newDenseTerrainUpdateBuilder(chunkPos.x(), chunkPos.y(), chunkPos.z())
    val info = BlockStateInfo.cache
    for (x in 0..15) {
        for (y in 0..15) {
            for (z in 0..15) {
                val blockState = getBlockState(x, y, z)
                val defaultBlockType = info.get(blockState)?.second ?: vsCore.blockTypes.air
                val fluid = FractionalFluidSources.fluidName(blockState)
                if (fluid == null) update.addBlock(x, y, z, defaultBlockType)
                else update.addBlock(x, y, z, defaultBlockType, sources.sourceFillAmount(level!!.dimensionId,
                    (chunkPos.x() shl 4) + x, (chunkPos.y() shl 4) + y, (chunkPos.z() shl 4) + z, fluid))
            }
        }
    }
    return update.build()
}

private val sectionPaletteIndices = ThreadLocal.withInitial { IntArray(4096) }

private fun LevelChunkSection.toDenseVoxelUpdateWithoutSourceAmounts(chunkPos: Vector3ic): VsiTerrainUpdate {
    val info = BlockStateInfo.cache
    @Suppress("UNCHECKED_CAST")
    val data = (states as? PalettedContainerAccessor<BlockState>)?.`vs$getData`()
    val palette = data?.palette()
    if (palette != null && palette.size in 1..256) {
        val types = Array(palette.size) { info.get(palette.valueFor(it))?.second ?: vsCore.blockTypes.air }
        if (types.all { it == types[0] }) {
            val uniform = if (types.size == 1) types else arrayOf(types[0])
            return vsCore.newDenseTerrainUpdate(chunkPos.x(), chunkPos.y(), chunkPos.z(), uniform, null)
        }
        val indices = sectionPaletteIndices.get()
        data.storage().unpack(indices)
        return vsCore.newDenseTerrainUpdate(chunkPos.x(), chunkPos.y(), chunkPos.z(), types, indices)
    }
    val update = vsCore.newDenseTerrainUpdateBuilder(chunkPos.x(), chunkPos.y(), chunkPos.z())
    if (palette is GlobalPalette<*>) {
        val indices = sectionPaletteIndices.get()
        data.storage().unpack(indices)
        for (i in indices.indices) {
            val type = info.getById(indices[i])?.second ?: vsCore.blockTypes.air
            update.addBlock(i and 15, i shr 8, (i shr 4) and 15, type)
        }
    } else {
        for (y in 0..15) for (z in 0..15) for (x in 0..15) {
            update.addBlock(x, y, z, info.get(getBlockState(x, y, z))?.second ?: vsCore.blockTypes.air)
        }
    }
    return update.build()
}

/**
 * Transforms [pos] from ship space to world space if a ship exists there.
 *
 * Different from [getWorldCoordinates(World, Vector3d)] only in that resolves the ship owning
 * [blockPos] rather than inferring it from [pos], which might be helpful at the boundaries of ships.
 */
fun Level?.getWorldCoordinates(blockPos: BlockPos, pos: Vector3d): Vector3d {
    return this.getLoadedShipManagingPos(blockPos)?.transform?.shipToWorld?.transformPosition(pos) ?: pos
}

fun Level.getShipsIntersecting(aabb: AABB): Iterable<Ship> = getShipsIntersecting(aabb.toJOML())
fun Level.getShipsIntersecting(aabb: AABBdc): Iterable<Ship> = allShips.getIntersecting(aabb, dimensionId)
fun Level?.transformAabbToWorld(aabb: AABB): AABB = transformAabbToWorld(aabb.toJOML()).toMinecraft()
fun Level?.transformAabbToWorld(aabb: AABBd) = this?.transformAabbToWorld(aabb, aabb) ?: aabb
fun Level?.transformAabbToWorld(aabb: AABBdc, dest: AABBd): AABBd {
    val ship = getShipManagingBounds(aabb) ?: return dest.set(aabb)
    return aabb.transform(ship.shipToWorld, dest)
}

internal fun Level?.getShipManagingBounds(aabb: AABBdc): Ship? {
    val ship = getShipManagingPos(aabb.minX(), aabb.minY(), aabb.minZ()) ?: return null
    return ship.takeIf { it.id == getShipManagingPos(aabb.maxX(), aabb.maxY(), aabb.maxZ())?.id }
}

/**
 * Like [transformAabbToWorld], but yields the actual OBB (center, three unit axes, half-extents)
 * rather than the loose AABB around it. Output layout matches [Intersectiond]'s `testObOb`.
 */
fun Level?.transformAabbToWorldObb(
    aabb: AABBdc,
    centerOut: Vector3d,
    axisXOut: Vector3d,
    axisYOut: Vector3d,
    axisZOut: Vector3d,
    halfExtentsOut: Vector3d,
) {
    transformAabbToObb(aabb, getShipManagingBounds(aabb)?.shipToWorld, centerOut, axisXOut, axisYOut, axisZOut, halfExtentsOut)
}

internal fun transformAabbToObb(
    aabb: AABBdc,
    transform: Matrix4dc?,
    centerOut: Vector3d,
    axisXOut: Vector3d,
    axisYOut: Vector3d,
    axisZOut: Vector3d,
    halfExtentsOut: Vector3d,
) {
    val cx = (aabb.minX() + aabb.maxX()) * 0.5
    val cy = (aabb.minY() + aabb.maxY()) * 0.5
    val cz = (aabb.minZ() + aabb.maxZ()) * 0.5
    val hx = (aabb.maxX() - aabb.minX()) * 0.5
    val hy = (aabb.maxY() - aabb.minY()) * 0.5
    val hz = (aabb.maxZ() - aabb.minZ()) * 0.5

    if (transform == null) {
        centerOut.set(cx, cy, cz)
        axisXOut.set(1.0, 0.0, 0.0)
        axisYOut.set(0.0, 1.0, 0.0)
        axisZOut.set(0.0, 0.0, 1.0)
        halfExtentsOut.set(hx, hy, hz)
        return
    }

    transform.transformPosition(centerOut.set(cx, cy, cz))
    transform.transformDirection(axisXOut.set(hx, 0.0, 0.0))
    transform.transformDirection(axisYOut.set(0.0, hy, 0.0))
    transform.transformDirection(axisZOut.set(0.0, 0.0, hz))
    val lx = axisXOut.length()
    val ly = axisYOut.length()
    val lz = axisZOut.length()
    halfExtentsOut.set(lx, ly, lz)
    if (lx > 0.0) axisXOut.div(lx)
    if (ly > 0.0) axisYOut.div(ly)
    if (lz > 0.0) axisZOut.div(lz)
}

/**
 * Execute [runnable] immediately iff the thread invoking this is the same as the game thread.
 * Otherwise, schedule [runnable] to run on the next tick.
 */
fun Level.executeOrSchedule(runnable: Runnable) {
    val blockableEventLoop: BlockableEventLoop<Runnable> = if (!this.isClientSide) {
        this.server!! as BlockableEventLoop<Runnable>
    } else {
        Minecraft.getInstance()
    }
    if (blockableEventLoop.isSameThread) {
        // For some reason MinecraftServer wants to schedule even when it's the same thread, so we need to add our own
        // logic
        runnable.run()
    } else {
        blockableEventLoop.execute(runnable)
    }
}

fun getShipMountedToData(passenger: Entity, partialTicks: Float? = null): ShipMountedToData? {
    // Sleeping in a ship-mounted bed counts as a mount relationship — render/cull/packet
    // paths then treat it like a vehicle ride. Offset matches vanilla setPosToBed.
    if (passenger is LivingEntity && passenger.isSleeping) {
        val sleepingPos = passenger.sleepingPos.orElse(null)
        if (sleepingPos != null) {
            val ship = passenger.level().getLoadedShipManagingPos(sleepingPos)
            if (ship != null) {
                val mountedPosInShip = Vector3d(
                    sleepingPos.x + 0.5,
                    sleepingPos.y + 0.6875,
                    sleepingPos.z + 0.5
                )
                if (passenger is Player && passenger.isLocalPlayer) {
                    val box = passenger.getDimensions(Pose.SLEEPING).makeBoundingBox(mountedPosInShip.toMinecraft())
                    mountedPosInShip.y += Entity.collideBoundingBox(passenger, Vec3(0.0, -1.0, 0.0), box, passenger.level(), emptyList()).y
                }
                return ShipMountedToData(ship, mountedPosInShip)
            }
        }
    }
    val vehicle = passenger.vehicle ?: return null
    if (vehicle is ShipMountedToDataProvider) {
        return vehicle.provideShipMountedToData(passenger, partialTicks)
    }
    val shipObjectEntityMountedTo =
        passenger.level().getLoadedShipManagingPos(vehicle.position().toJOML()) ?: return null
    val t = partialTicks ?: 1.0f
    val base = vehicle.getPosition(t)
    val edge = WorldMountOffset.attachment(vehicle, passenger)
    val seat = edge?.position(base, WorldMountOffset.heading(vehicle, t), t)
        ?: base.add(0.0, vehicle.passengersRidingOffset + passenger.myRidingOffset, 0.0)
    return ShipMountedToData(shipObjectEntityMountedTo, seat.toJOML())
}

fun getShipMountedTo(entity: Entity): LoadedShip? {
    return getShipMountedToData(entity)?.shipMountedTo
}

fun Level.isPositionSealed(pos: BlockPos): Boolean {
    val result = this.shipObjectWorld.isIsolatedAir(pos.x, pos.y, pos.z, this.dimensionId)
    return result == ConnectionStatus.DISCONNECTED || result == ConnectionStatus.UNKNOWN
}

fun Level.isPositionMaybeSealed(pos: BlockPos): Boolean {
    val result = this.shipObjectWorld.isIsolatedAir(pos.x, pos.y, pos.z, this.dimensionId)
    return result == ConnectionStatus.DISCONNECTED || result == ConnectionStatus.UNKNOWN
}

/**
 * Applies the ship velocity, inluding angular velocity, to the entity.
 * Useful for cases like launching something on a ship.
 */
fun Entity?.applyShipVelocity(ship: Ship?) {
    if (this == null || ship == null) return
    val relPos = this.position().toJOML().sub(ship.transform.positionInWorld)
    val shipSpeed = Vector3d(ship.velocity)
        .add(ship.angularVelocity.cross(relPos, Vector3d()))
        .mul(0.05)
    this.push(shipSpeed.x, shipSpeed.y, shipSpeed.z)
}

/**
 * Is the [BlockState] in the `assemble_blacklist`
 * ([ValkyrienSkiesMod.ASSEMBLE_BLACKLIST]) block tag
 */
@Suppress("unused")
fun BlockState?.inAssemblyBlacklist(): Boolean {
    return this?.`is`(ASSEMBLE_BLACKLIST) ?: false
}

/**
 * Calls the consumer [f] for every (integer) position in the AABBic.
 *
 * This function is expensive, don't call it too often.
 */
fun AABBic.forEach(f: (Int, Int, Int) -> Unit) {
    for (x in this.minX()..this.maxX()) {
        for (y in this.minY()..this.maxY()) {
            for (z in this.minZ()..this.maxZ()) {
                f.invoke(x, y, z)
            }
        }
    }
}

/**
 * Will attempt to rename the ServerShip to the newSlug,
 * but if an existing ship is found with that slug it will
 * append a number like `-1` to the slug to make them unique.
 * Not technically required, slugs _can_ be duplicated, but
 * highly recommended.
 */
fun ServerShip.safeRenameTo(level: ServerLevel, newSlug: String) {
    var newSlug = newSlug
    var safeLimit = 0
    while (safeLimit < 50) {
        safeLimit += 1
        run breaking@ {
            level.allShips.forEach {
                if (it.slug == newSlug) {
                    val suffix = newSlug.split("-").last()
                    if (suffix.toIntOrNull() != null) {
                        val newNum = suffix.toInt() + 1
                        newSlug = newSlug.dropLast(suffix.length)
                        newSlug += newNum.toString()
                    } else {
                        newSlug += "-1"
                    }
                    // search all slugs again
                    return@breaking
                }
            }
        }
    }
    this.slug = newSlug
}
