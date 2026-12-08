@file:JvmName("ValkyrienSkies")
package org.valkyrienskies.mod.api

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Position
import net.minecraft.core.Vec3i
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerChunkCache
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.thread.BlockableEventLoop
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockAndTintGetter
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.structure.StructureStart
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import org.joml.Matrix3f
import org.joml.Matrix4d
import org.joml.Matrix4dc
import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.joml.Quaterniondc
import org.joml.Quaternionf
import org.joml.Quaternionfc
import org.joml.Vector2f
import org.joml.Vector2fc
import org.joml.Vector2i
import org.joml.Vector2ic
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.Vector3f
import org.joml.Vector3i
import org.joml.Vector3ic
import org.joml.Vector4f
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBic
import org.slf4j.LoggerFactory
import org.valkyrienskies.core.api.bodies.ClientVsBody
import org.valkyrienskies.core.api.bodies.LoadedServerVsBody
import org.valkyrienskies.core.api.bodies.QueryableVsBodyData
import org.valkyrienskies.core.api.bodies.ServerVsBody
import org.valkyrienskies.core.api.bodies.VsBody
import org.valkyrienskies.core.api.bodies.properties.BodyTransform
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.LoadedShip
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.api.util.functions.DoubleTernaryConsumer
import org.valkyrienskies.core.api.util.functions.IntTernaryConsumer
import org.valkyrienskies.core.api.world.LevelYRange
import org.valkyrienskies.core.api.world.connectivity.ConnectionStatus
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.internal.VsiCore
import org.valkyrienskies.core.internal.collision.VsiEntityPolygonCollider
import org.valkyrienskies.core.internal.world.VsiClientShipWorld
import org.valkyrienskies.core.internal.world.VsiPlayer
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.core.internal.world.VsiShipWorld
import org.valkyrienskies.core.internal.world.chunks.VsiTerrainUpdate
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.CompatUtil
import org.valkyrienskies.mod.common.IShipObjectWorldClientProvider
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider
import org.valkyrienskies.mod.common.VS2ChunkAllocator
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.ValkyrienSkiesMod.ASSEMBLE_BLACKLIST
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.entity.ShipMountedToData
import org.valkyrienskies.mod.common.entity.ShipMountedToDataProvider
import org.valkyrienskies.mod.common.fluid.FractionalFluidSources
import org.valkyrienskies.mod.common.util.DimensionIdProvider
import org.valkyrienskies.mod.common.util.EntityDragger.serversidePosition
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils
import org.valkyrienskies.mod.common.util.GameToPhysicsAdapter
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider
import org.valkyrienskies.mod.common.util.MinecraftPlayer
import org.valkyrienskies.mod.common.util.ShipShadows
import org.valkyrienskies.mod.mixin.accessors.entity.EntityAccessor
import org.valkyrienskies.mod.mixinducks.world.entity.PlayerDuck
import java.util.function.Consumer
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.math.floor
import kotlin.math.sqrt

@get:JvmName("vsCore")
val vsCore: VsiCore get() = ValkyrienSkiesMod.vsCore
@get:JvmName("entityPolygonCollider")
val entityPolygonCollider: VsiEntityPolygonCollider get() = vsCore.entityPolygonCollider
@get:JvmName("solidShapeUtils")
val solidShapeUtils get() = vsCore.solidShapeUtils
@get:JvmName("blockTypes")
val blockTypes get() = vsCore.blockTypes

/**
 * The singleton instance of [VsApi].
 */
@get:JvmName("api")
val vsApi: VsApi by lazy {
    try {
        val modClass = Class.forName("org.valkyrienskies.mod.common.ValkyrienSkiesMod")
        val getApi = modClass.getDeclaredMethod("getApi")
        val instance = getApi.invoke(null) as VsApi

        instance
    } catch (ex: Exception) {
        throw IllegalStateException("Failed initialize the Valkyrien Skies API. " +
            "Suggestion: Ensure that you have Valkyrien Skies installed.", ex)
    }
}

fun isConnectivityEnabled(isClient: Boolean): Boolean {
    return if (isClient) {
        VSGameConfig.CLIENT.Connectivity.enableClientConnectivity
    } else {
        VSCoreConfig.SERVER.sp.enableConnectivity
    }
}

// region non-extension util stuff
/**
 * Make a new [AABBd] with its center at [x], [y], [z] and a radius of [r].
 */
fun aabbWithRadius(x: Double, y: Double, z: Double, r: Double): AABBd =
    AABBd(x - r, y - r, z - y, x + r, y + r, z + r)

/**
 * Make a new [AABBd] with its center at [center] and a radius of [r].
 */
fun aabbWithRadius(center: Position, r: Double): AABBd =
    aabbWithRadius(center.x(), center.y(), center.z(), r)

/**
 * Make a new [AABBd] with its center at [center] and a radius of [r].
 */
fun aabbWithRadius(center: Vector3dc, r: Double): AABBd =
    aabbWithRadius(center.x(), center.y(), center.z(), r)

/**
 * Make a new [AABBd] with its center at [center] and a radius of [r].
 */
fun aabbWithRadius(center: Vec3i, r: Double): AABBd =
    aabbWithRadius(center.x.toDouble(), center.y.toDouble(), center.z.toDouble(), r)

private val levelResourceKeyMap: MutableMap<DimensionId, ResourceKey<Level>> = HashMap()

/**
 * Get the resource key corresponding to the given [dimensionId]. If the given [dimensionId]
 * is not a valid format, returns `null`
 */
fun getResourceKey(dimensionId: DimensionId): ResourceKey<Level>? {
    val cached = levelResourceKeyMap[dimensionId]
    if (cached == null) {
        val toReturn = dimensionId.toResourceKey() ?: return null
        levelResourceKeyMap[dimensionId] = toReturn
        return toReturn
    }
    return cached
}
// endregion

// region misc extensions
/**
 * The vanilla [Player] associated with this [VsiPlayer].
 */
val VsiPlayer.mcPlayer: Player get() = (this as MinecraftPlayer).playerEntityReference.get()!!

/**
 * The vs2 [MinecraftPlayer] associated with this [Player].
 */
val Player.playerWrapper: MinecraftPlayer get() = (this as PlayerDuck).vs_getPlayer()

/**
 * Convert this resource key into a [String]/[DimensionId]
 */
fun ResourceKey<Level>.toDimensionId() =
    "${registry()}:${location()}"

/**
 * Convert this [DimensionId] into a [ResourceKey], or null if this [DimensionId] is
 * not formatted correctly.
 */
fun DimensionId.toResourceKey(): ResourceKey<Level>? {
    try {
        val (registryNamespace, registryName, namespace, name) = split(":")
        return ResourceKey.create(ResourceLocation(registryNamespace, registryName), ResourceLocation(namespace, name))
    } catch (e: IndexOutOfBoundsException) { // not a valid format
        return null
    }
}

/**
 * Is the [BlockState] in the `assemble_blacklist`
 * ([ValkyrienSkiesMod.ASSEMBLE_BLACKLIST]) block tag
 */
fun BlockState?.inAssemblyBlacklist(): Boolean {
    return this?.`is`(ASSEMBLE_BLACKLIST) ?: false
}

fun <T : Ship> VsiQueryableShipData<T>.dimension(level: Level?) =
    getByDimension(level?.dimensionId)

fun <T : VsBody> QueryableVsBodyData<T>.dimension(level: Level?) =
    getByDimension(level?.dimensionId)

@GameTickOnly
fun BlockAndTintGetter.shipAwareSkyBrightness(pos: BlockPos, original: Int): Int {
    if (this !is ServerLevel) return original
    val ship = getShipManagingPos(pos) ?: return ShipShadows.skyBrightness(this, pos, original)

    val rendered = ship.transformToWorld(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) // todo: maybe just ship.transformToWorld(pos) because we convert it back to a pos?

    val worldSky = getBrightness(LightLayer.SKY, BlockPos.containing(rendered.x, rendered.y, rendered.z))
    return ShipShadows.skyBrightness(this, pos, original.coerceAtMost(worldSky))
}

@GameTickOnly
fun BlockAndTintGetter.shipAwareBlockBrightness(pos: BlockPos, original: Int): Int {
    if (this !is ServerLevel) return original
    val ship = getShipManagingPos(pos) ?: return original

    val world = ship.transformToWorld(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)  // todo: maybe just ship.transformToWorld(pos) because we convert it back to a pos?
    return original.coerceAtLeast(getBrightness(LightLayer.BLOCK, BlockPos.containing(world.x, world.y, world.z)))
}

@GameTickOnly
fun BlockAndTintGetter.shipAwareCombinedBrightness(pos: BlockPos, skyDarken: Int, original: Int): Int {
    if (this !is ServerLevel) return original

    val shipSky = getBrightness(LightLayer.SKY, pos)
    val rendered = transformToWorld(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
    val worldSky = getBrightness(LightLayer.SKY, BlockPos.containing(rendered.x, rendered.y, rendered.z))

    val shadowSky = ShipShadows.skyBrightness(this, pos, shipSky.coerceAtMost(worldSky))
    val adjustedSky = 0.coerceAtLeast(shadowSky - skyDarken)
    val shipBlock = getBrightness(LightLayer.BLOCK, pos)
    val worldBlock = getBrightness(LightLayer.BLOCK, BlockPos.containing(rendered.x, rendered.y, rendered.z))
    return adjustedSky.coerceAtLeast(shipBlock.coerceAtLeast(worldBlock))
}
// endregion

// region Entity extensions
/**
 * Convenience function for
 * `entity.level().getShipManagingPos(entity.position())`.
 *
 * @see getShipManagingPos
 */
@GameTickOnly
fun Entity?.getShipManaging(): Ship? = this?.let { this.level().getShipManagingPos(this.position()) }

@GameTickOnly
fun Entity?.getEnclosingShip(): Ship? {
    if (this !is IEntityDraggingInformationProvider) return null
    val info = this.draggingInformation
    if (!info.isEntityBeingDraggedByAShip()) return null
    val shipId = info.lastShipStoodOn ?: return null
    return level()?.shipWorld?.loadedShips?.getById(shipId)
}

/**
 * Like [Entity.distanceToSqr] except the destination is transformed into world coordinates if it is a ship
 */
@GameTickOnly
fun Entity.shipAwareDistanceToSqr(x: Double, y: Double, z: Double): Double {
    val pos = getShipMountedToData()?.mountPosInShip?.toMinecraft() ?: this.serversidePosition()
    return level().distanceSquared(x, y, z, pos.x, pos.y, pos.z)
}


data class ShipBlock(@JvmField val ship: Ship, @JvmField val shipLocalBlockPos: BlockPos)

@GameTickOnly
fun Entity?.getShipBlockStoodOn(probeDepth: Double): ShipBlock? {
    this ?: return null
    val level = level()
    val foot = Vector3d(this.x, this.boundingBox.minY - probeDepth, this.z)
    val probe = AABBd(foot.x - 0.5, foot.y - 0.5, foot.z - 0.5, foot.x + 0.5, foot.y + 0.5, foot.z + 0.5)
    for (ship in level.getShipsIntersecting(probe)) {
        val local = ship.transformToWorld(foot, Vector3d())
        val centerPos = BlockPos.containing(local.x, local.y, local.z)
        if (!level.getBlockState(centerPos).isAir) return ShipBlock(ship, centerPos)

        val belowLocal = ship.transformToWorld(Vector3d(foot.x, foot.y - 1.0, foot.z))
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
            ship.transformToWorld(cornerScratch)
            val cornerPos = BlockPos.containing(cornerScratch.x, cornerScratch.y, cornerScratch.z)
            val cornerLong = cornerPos.asLong()
            if (cornerLong == centerLong || cornerLong == lastSeen) continue
            lastSeen = cornerLong
            if (!level.getBlockState(cornerPos).isAir) return ShipBlock(ship, cornerPos)
        }
    }
    return null
}

@GameTickOnly
fun Entity?.getShipStoodOn(): Ship? = getShipBlockStoodOn(0.2)?.ship


/**
 * Applies the ship velocity, including angular velocity, to the entity.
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

@GameTickOnly
fun Entity.getShipMountedToData(partialTicks: Float? = null): ShipMountedToData? {
    if (this is LivingEntity && this.isSleeping) {
        val sleepingPos = this.sleepingPos.orElse(null)
        if (sleepingPos != null) {
            val ship = this.level().getLoadedShipManagingPos(sleepingPos)
            if (ship != null) {
                val mountedPosInShip: Vector3dc = Vector3d(
                    sleepingPos.x + 0.5,
                    sleepingPos.y + 0.6875,
                    sleepingPos.z + 0.5
                )
                return ShipMountedToData(ship, mountedPosInShip)
            }
        }
    }

    val vehicle = this.vehicle ?: return null
    if (vehicle is ShipMountedToDataProvider)
        return vehicle.provideShipMountedToData(this, partialTicks)

    val shipObjectEntityMountedTo = this.level().getLoadedShipManagingPos(vehicle.position().toJOML()) ?: return null
    val offset = Vector3d()
    (vehicle as EntityAccessor).callPositionRider(this) { _, x, y, z -> offset.set(x, y, z).sub(vehicle.position().toJOML()) }
    val mountedPosInShip: Vector3dc = vehicle.getPosition(partialTicks ?: 0.0f).toJOML().add(offset)

    return ShipMountedToData(shipObjectEntityMountedTo, mountedPosInShip)
}

@GameTickOnly
fun Entity.getShipMountedTo(): LoadedShip? =
    getShipMountedToData()?.shipMountedTo

@GameTickOnly
fun Entity.shipAwareEntityLightLevelDependentMagicValue(): Float? {
    val level = level()
    if (level !is ServerLevel) return null
    val ship = getEnclosingShip() ?: return null
    val worldPos = BlockPos.containing(x, eyeY, z)
    val shipyard = ship.transform.worldToShip.transformPosition(
        x, eyeY, z, Vector3d()
    )
    val shipyardPos = BlockPos.containing(shipyard.x, shipyard.y, shipyard.z)
    val shipSky = level.getBrightness(LightLayer.SKY, shipyardPos)
    val worldSky = ShipShadows.skyBrightness(level, shipyardPos, level.getBrightness(LightLayer.SKY, worldPos))
    val effectiveSky = 0.coerceAtLeast(shipSky.coerceAtMost(worldSky) - level.skyDarken)
    val shipBlock = level.getBrightness(LightLayer.BLOCK, shipyardPos)
    val worldBlock = level.getBrightness(LightLayer.BLOCK, worldPos)
    val rawBrightness = effectiveSky.coerceAtLeast(shipBlock.coerceAtLeast(worldBlock))
    val brightness = rawBrightness / 15.0f
    val scaled = brightness / (4.0f - 3.0f * brightness)
    val ambient = level.dimensionType().ambientLight()
    return scaled + ambient * (1.0f - scaled)
}

@GameTickOnly
fun Entity.shipMountedSpawnSeedPos(): BlockPos {
    val ship = getShipStoodOn() ?: return blockPosition()
    val local = ship.transform.worldToShip.transformPosition(x, y, z, Vector3d())
    return BlockPos.containing(local.x, local.y, local.z)
}
// endregion

// region Level extension properties
/**
 * The String/[DimensionId] used within vs-core for representing this [Level].
 */
val Level.dimensionId: DimensionId
    get() = (this as DimensionIdProvider).dimensionId

/**
 * Nullable shipWorld.
 * @see shipWorld
 */
@GameTickOnly
val Level?.shipWorldNullable: VsiShipWorld?
    get() = when {
        this == null -> null
        this is ServerLevel -> this.shipWorldNullable
        this is ClientLevel && this.isClientSide -> this.shipWorldNullable
        else -> null
    }

/**
 * the [VsiShipWorld] for this level, or throws an error if there is no shipWorld for this level.
 * Note that although this takes a level, the given ship world is not specific to this level. If you need ships or bodies filtered
 * by this specific level, see [allShips], [loadedShips], [unloadedShips], [allBodies], [unloadedBodies]
 */
@GameTickOnly
val Level?.shipWorld: VsiShipWorld
    get() = shipWorldNullable ?: error("No shipWorld for this level: ${this?.javaClass?.simpleName ?: "null"}")

/**
 * Returns a [VsiQueryableShipData] which you can use to query all ships in this dimension,
 * loaded and unloaded. This can be slow if the ship is not loaded, and we need to fetch it from disk.
 * If you need all ships regardless of dimension, use [allShipsGlobal]
 */
@GameTickOnly val Level?.allShips get() = this?.shipWorld?.allShips?.dimension(this)
/**
 * Returns a [VsiQueryableShipData] which you can use to query unloaded ships in this dimension.
 * If you need unloaded ships regardless of dimension, use [unloadedShipsGlobal]
 */
@GameTickOnly val Level?.unloadedShips get() = this?.shipWorld?.unloadedShips?.dimension(this)
/**
 * Returns a [VsiQueryableShipData] which you can use to query loaded ships in this dimension.
 * If you need loaded ships regardless of dimension, use [loadedShipsGlobal]
 */
@GameTickOnly val Level?.loadedShips get() = this?.shipWorld?.loadedShips?.dimension(this)

/**
 * Returns a [QueryableVsBodyData] which you can use to query all bodies in this dimension.
 * If you need all bodies regardless of dimension, use [allBodiesGlobal]
 */
@GameTickOnly val Level?.allBodies get() = this?.shipWorld?.allBodies?.dimension(this)
/**
 * Returns a [QueryableVsBodyData] which you can use to query unloaded bodies in this dimension.
 * If you need unloaded bodies regardless of dimension, use [unloadedBodiesGlobal]
 */
@GameTickOnly val Level?.unloadedBodies get() = this?.shipWorld?.unloadedBodies?.dimension(this)

/**
 * Returns a [VsiQueryableShipData] which you can use to query all ships, regardless of dimension.
 * If you need all ships filtered by dimension, use [allShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val Level?.allShipsGlobal get() = this?.shipWorld?.allShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query unloaded ships, regardless of dimension.
 * If you need unloaded ships filtered by dimension, use [unloadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val Level?.unloadedShipsGlobal get() = this?.shipWorld?.unloadedShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query loaded ships, regardless of dimension.
 * If you need loaded ships filtered by dimension, use [loadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val Level?.loadedShipsGlobal get() = this?.shipWorld?.loadedShips

/**
 * Returns a [QueryableVsBodyData] which you can use to query all bodies, regardless of dimension.
 * If you need all bodies filtered by dimension, use [allBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val Level?.allBodiesGlobal get() = this?.shipWorld?.allBodies
/**
 * Returns a [QueryableVsBodyData] which you can use to query unloaded bodies, regardless of dimension.
 * If you need unloaded bodies filtered by dimension, use [unloadedBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val Level?.unloadedBodiesGlobal get() = this?.shipWorld?.unloadedBodies

val Level.yRange get() = LevelYRange(minBuildHeight, maxBuildHeight - 1)

/**
 * The [GameToPhysicsAdapter] for this level. Equivalent to
 * `ValkyrienSkiesMod.getOrCreateGTPA(this.dimensionId)`
 */
val Level.gameToPhysicsAdapter get() = ValkyrienSkiesMod.getOrCreateGTPA(dimensionId)
// endregion

// region Level get ship, bodies, for each, shipyard checks
@GameTickOnly
fun Level?.getShipById(id: ShipId): Ship? =
    allShips?.getById(id)

@GameTickOnly
fun Level?.getLoadedShipById(id: ShipId): LoadedShip? =
    loadedShips?.getById(id)

@GameTickOnly
fun Level?.forAllShips(cb: Consumer<Ship>) =
    allShips?.forEach(cb)

@GameTickOnly
fun Level?.forLoadedShips(cb: Consumer<LoadedShip>) =
    loadedShips?.forEach(cb)

@GameTickOnly
fun Level?.forAllBodies(cb: Consumer<VsBody>) =
    allBodies?.forEach(cb)

@GameTickOnly
fun Level?.isChunkPosInShipyard(chunkX: Int, chunkZ: Int) =
    this != null && this.shipWorldNullable?.isChunkInShipyard(chunkX, chunkZ, dimensionId) ?: false

@GameTickOnly
fun Level?.isPosInShipyard(x: Int, z: Int): Boolean =
    isChunkInShipyard(x shr 4, z shr 4)

@GameTickOnly
fun Level?.isPosInShipyard(x: Double, z: Double): Boolean =
    isPosInShipyard(x.toInt(), z.toInt())

@GameTickOnly
fun Level?.isPosInShipyard(pos: Vector3dc): Boolean =
    isPosInShipyard(pos.x(), pos.z())

@GameTickOnly
fun Level?.isPosInShipyard(pos: Position): Boolean =
    isPosInShipyard(pos.x(), pos.y())

@GameTickOnly
fun Level?.isPosInShipyard(pos: Vec3i): Boolean =
    isPosInShipyard(pos.x, pos.z)

@GameTickOnly
fun Level?.getShipByIdGlobal(id: ShipId): Ship? =
    allShipsGlobal?.getById(id)

@GameTickOnly
fun Level?.getLoadedShipByIdGlobal(id: ShipId): LoadedShip? =
    loadedShipsGlobal?.getById(id)

@GameTickOnly
fun Level?.forAllShipsGlobal(cb: Consumer<Ship>) =
    allShipsGlobal?.forEach(cb)

@GameTickOnly
fun Level?.forLoadedShipsGlobal(cb: Consumer<LoadedShip>) =
    loadedShipsGlobal?.forEach(cb)

@GameTickOnly
fun Level?.forAllBodiesGlobal(cb: Consumer<VsBody>) =
    allBodiesGlobal?.forEach(cb)

@GameTickOnly
fun Level?.sameShip(pos1: Vector3dc, pos2: Vector3dc) =
    getShipManagingPos(pos1) == getShipManagingPos(pos2)

@GameTickOnly
fun Level?.sameShip(pos1: Position, pos2: Position) =
    getShipManagingPos(pos1) == getShipManagingPos(pos2)

@GameTickOnly
fun Level?.sameShip(pos1: Vec3i, pos2: Vec3i) =
    getShipManagingPos(pos1) == getShipManagingPos(pos2)

@GameTickOnly
fun Level?.sameLoadedShip(pos1: Vector3dc, pos2: Vector3dc) =
    getLoadedShipManagingPos(pos1) == getLoadedShipManagingPos(pos2)

@GameTickOnly
fun Level?.sameLoadedShip(pos1: Position, pos2: Position) =
    getLoadedShipManagingPos(pos1) == getLoadedShipManagingPos(pos2)

@GameTickOnly
fun Level?.sameLoadedShip(pos1: Vec3i, pos2: Vec3i) =
    getLoadedShipManagingPos(pos1) == getLoadedShipManagingPos(pos2)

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
 * only reach FULL status, so they won't pass [ServerChunkCache.isPositionTicking]. For those chunks we accept a
 * non-null [ServerChunkCache.getChunkNow].
 */
fun Level.isChunkLoadedForVS(pos: ChunkPos): Boolean {
    if (VS2ChunkAllocator.isChunkInShipyardCompanion(pos.x, pos.z)) {
        return (chunkSource as ServerChunkCache).getChunkNow(pos.x, pos.z) != null
    }
    return isTickingChunk(pos)
}

// endregion

// region Level misc

/**
 * Execute [runnable] immediately if the thread invoking this is the same as the game thread.
 * Otherwise, schedule [runnable] to run on the next tick.
 */
@Suppress("unchecked_cast")
fun Level.executeOrSchedule(runnable: Runnable) {
    val blockableEventLoop: BlockableEventLoop<Runnable> = if (!this.isClientSide) {
        this.server!! as BlockableEventLoop<Runnable>
    } else {
        Minecraft.getInstance()
    }

    if (blockableEventLoop.isSameThread) runnable.run()
    else blockableEventLoop.execute(runnable)
}

@GameTickOnly
fun Level.shipAwareCanSeeSky(pos: BlockPos): Boolean {
    val ship = getShipManagingPos(pos)
    val worldPos = if (ship != null) {
        val world = ship.transform.shipToWorld.transformPosition(
            pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, Vector3d()
        )
        BlockPos.containing(world.x, world.y, world.z)
    } else pos

    if (!canSeeSky(worldPos)) return false

    val heightInclShips = CompatUtil.getWorldHeightmapPosIncludingShips(
        this, Heightmap.Types.MOTION_BLOCKING, worldPos
    )

    return worldPos.y + 1 >= heightInclShips.y
}

@GameTickOnly
fun LevelAccessor.shipProjectedWorldY(pos: BlockPos, original: Int): Int {
    if (this !is ServerLevel) return original
    val ship = getShipManagingPos(pos) ?: return original
    val rendered = ship.transformToWorld(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
    return floor(rendered.y).toInt()
}

fun LevelChunkSection.toDenseVoxelUpdate(chunkPos: Vector3ic, level: Level? = null): VsiTerrainUpdate {
    val sources = (level as? ServerLevel)?.let(FractionalFluidSources::forLevel)?.takeIf {
        it.size != 0 && it.hasChunk(level.dimensionId, chunkPos.x(), chunkPos.y(), chunkPos.z())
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
                else update.addBlock(x, y, z, defaultBlockType, sources.sourceFillAmount(level.dimensionId,
                    (chunkPos.x() shl 4) + x, (chunkPos.y() shl 4) + y, (chunkPos.z() shl 4) + z, fluid))
            }
        }
    }
    return update.build()
}

@GameTickOnly // dunno why either of these exist, and they seem to be the exact same but flooding is black magic
fun Level.isPositionSealed(pos: BlockPos): Boolean {
    val result = shipWorld.isIsolatedAir(pos.x, pos.y, pos.z, dimensionId)
    return result == ConnectionStatus.DISCONNECTED || result == ConnectionStatus.UNKNOWN
}

@GameTickOnly
fun Level.isPositionMaybeSealed(pos: BlockPos): Boolean {
    val result = shipWorld.isIsolatedAir(pos.x, pos.y, pos.z, dimensionId)
    return result == ConnectionStatus.DISCONNECTED || result == ConnectionStatus.UNKNOWN
}

private fun LevelChunkSection.toDenseVoxelUpdateWithoutSourceAmounts(chunkPos: Vector3ic): VsiTerrainUpdate {
    val update = vsCore.newDenseTerrainUpdateBuilder(chunkPos.x(), chunkPos.y(), chunkPos.z())
    val info = BlockStateInfo.cache
    for (x in 0..15) {
        for (y in 0..15) {
            for (z in 0..15) {
                val blockState = getBlockState(x, y, z)
                update.addBlock(x, y, z, info.get(blockState)?.second ?: vsCore.blockTypes.air)
            }
        }
    }
    return update.build()
}

// endregion

// region Level getShip/LoadedShipMangingPos, ships and bodies intersecting/inside/containing

@GameTickOnly
fun Level?.getShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipManagingPosImpl(this, chunkX, chunkZ)

@GameTickOnly
fun Level?.getShipManagingPos(pos: Vec3i) =
    getShipManagingPos(pos.x shr 4, pos.z shr 4)

@GameTickOnly
fun Level?.getShipManagingPos(pos: Position) =
    getShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun Level?.getShipManagingPos(pos: Vector3dc) =
    getShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun Level?.getShipManagingPos(posX: Double, posZ: Double) =
    getShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

@GameTickOnly
fun Level?.getShipManagingPos(chunkPos: ChunkPos) =
    getShipManagingPos(chunkPos.x, chunkPos.z)

@GameTickOnly
fun Level?.getShipInside(aabb: AABBdc): Ship? {
    val ship1 = getShipManagingPos(aabb.minX(), aabb.minZ()) ?: return null
    val ship2 = getShipManagingPos(aabb.maxX(), aabb.maxZ()) ?: return null

    return if (ship1.id == ship2.id) ship1 else null
}

@GameTickOnly
fun Level?.getShipInside(aabb: AABB): Ship? {
    val ship1 = getShipManagingPos(aabb.minX, aabb.minZ) ?: return null
    val ship2 = getShipManagingPos(aabb.maxX, aabb.maxZ) ?: return null

    return if (ship1.id == ship2.id) ship1 else null
}


@GameTickOnly
fun Level?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getLoadedShipManagingPosImpl(this, chunkX, chunkZ)

@GameTickOnly
fun Level?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

@GameTickOnly
fun Level?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun Level?.getLoadedShipManagingPos(pos: Position) =
    getLoadedShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun Level?.getLoadedShipManagingPos(posX: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

@GameTickOnly
fun Level?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

/**
 * Returns all the ships whose AABBs contain x/y/z
 */
@GameTickOnly
fun Level?.getShipsIntersecting(x: Double, y: Double, z: Double): Iterable<Ship> =
    getShipsIntersecting(AABBd(x, y, z, x, y, z))

@GameTickOnly
fun Level?.getShipsIntersecting(pos: Position): Iterable<Ship> =
    getShipsIntersecting(AABBd(pos.toJOML(), pos.toJOML()))

@GameTickOnly
fun Level?.getShipsIntersecting(pos: Vector3dc): Iterable<Ship> =
    getShipsIntersecting(AABBd(pos, pos))

@GameTickOnly
fun Level?.getShipsIntersecting(pos: Vec3i): Iterable<Ship> =
    getShipsIntersecting(AABBd(pos.toJOMLd(), pos.toJOMLd()))

@GameTickOnly
fun Level?.getShipsIntersecting(aabb: AABB): Iterable<Ship> =
    getShipsIntersecting(aabb.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 *
 * @param aabb The bounding box in world space to check
 *
 * @return An iterable containing all ships whos AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getShipsIntersecting(aabb: AABBdc?): Iterable<Ship> =
    if (aabb == null) emptyList() else this?.allShips?.getIntersecting(aabb, dimensionId) ?: emptyList()

/**
 * Returns all the ships whose AABBs contain x/y/z
 */
@GameTickOnly
fun Level?.getLoadedShipsIntersecting(x: Double, y: Double, z: Double): Iterable<LoadedShip> =
    getLoadedShipsIntersecting(AABBd(x, y, z, x, y, z))

@GameTickOnly
fun Level?.getLoadedShipsIntersecting(aabb: AABB): Iterable<LoadedShip> =
    getLoadedShipsIntersecting(aabb.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getLoadedShipsIntersecting(aabb: AABBdc?): Iterable<LoadedShip> =
    if (aabb == null) emptyList() else this?.loadedShips?.getIntersecting(aabb, dimensionId) ?: emptyList()


/**
 * Returns all the bodies whose AABBs contain x/y/z
 */
@GameTickOnly
fun Level?.getBodiesIntersecting(x: Double, y: Double, z: Double): Iterable<VsBody> =
    getBodiesIntersecting(AABBd(x, y, z, x, y, z))

@GameTickOnly
fun Level?.getBodiesIntersecting(aabb: AABB): Iterable<VsBody> =
    getBodiesIntersecting(aabb.toJOML())

/**
 * Returns all the bodies whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getBodiesIntersecting(aabb: AABBdc?): Iterable<VsBody> =
    if (aabb == null) emptyList() else this?.allBodies?.getIntersecting(aabb, dimensionId) ?: emptyList()


@GameTickOnly
fun Level?.getShipsInside(aabb: AABB): Iterable<Ship> =
    getShipsInside(aabb.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 *
 * @param aabb The bounding box in world space to check
 *
 * @return An iterable containing all ships whos AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getShipsInside(aabb: AABBdc?): Iterable<Ship> =
    if (aabb == null) emptyList() else this?.allShips?.getInside(aabb, dimensionId) ?: emptyList()


@GameTickOnly
fun Level?.getLoadedShipsInside(aabb: AABB): Iterable<LoadedShip> =
    getLoadedShipsInside(aabb.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getLoadedShipsInside(aabb: AABBdc?): Iterable<LoadedShip> =
    if (aabb == null) emptyList() else this?.loadedShips?.getInside(aabb, dimensionId) ?: emptyList()



@GameTickOnly
fun Level?.getBodiesInside(aabb: AABB): Iterable<VsBody> =
    getBodiesInside(aabb.toJOML())

/**
 * Returns all the bodies whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getBodiesInside(aabb: AABBdc?): Iterable<VsBody> =
    if (aabb == null) emptyList() else this?.allBodies?.getInside(aabb, dimensionId) ?: emptyList()

@GameTickOnly
fun Level?.getShipsContaining(aabb: AABB?): Iterable<Ship> =
    getShipsContaining(aabb?.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 *
 * @param aabb The bounding box in world space to check
 *
 * @return An iterable containing all ships whos AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getShipsContaining(aabb: AABBdc?): Iterable<Ship> =
    if (aabb == null) emptyList() else this?.allShips?.getContaining(aabb, dimensionId) ?: emptyList()


@GameTickOnly
fun Level?.getLoadedShipsContaining(aabb: AABB?): Iterable<LoadedShip> =
    getLoadedShipsContaining(aabb?.toJOML())

/**
 * Returns all the ships whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getLoadedShipsContaining(aabb: AABBdc?): Iterable<LoadedShip> =
    if (aabb == null) emptyList() else this?.loadedShips?.getContaining(aabb, dimensionId) ?: emptyList()



@GameTickOnly
fun Level?.getBodiesContaining(aabb: AABB?): Iterable<VsBody> =
    getBodiesContaining(aabb?.toJOML())

/**
 * Returns all the bodies whose AABBs intersect [aabb]
 */
@GameTickOnly
fun Level?.getBodiesContaining(aabb: AABBdc?): Iterable<VsBody> =
    if (aabb == null) emptyList() else this?.allBodies?.getContaining(aabb, dimensionId) ?: emptyList()

// endregion

// region Level transform ship pos to world
/**
 * Get the ship at [x], [y], [z], and use it to transform [x], [y], [z] from
 * ship space into world space, and store the result in [dest]. If there is no
 * ship at the given position, the untransformed position is the result.
 *
 * @param x The x-coordinate in ship space
 * @param y The y-coordinate in ship space
 * @param z The z-coordinate in ship space
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(x, z)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)

/**
 * Get the ship at [shipAtX], [shipAtZ], and use it to transform [x], [y], [z]
 * from ship space into world space, and store the result in [dest]. If there
 * is no ship at the given position, the untransformed position is the result.
 *
 * @param shipAtX The x-coordinate of the ship in ship space
 * @param shipAtX The z-coordinate of the ship in ship space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)

/**
 * Get the ship at [shipAt], and use it to transform [x], [y], [z] from ship
 * space into world space, and store the result in [dest]. If there is no ship
 * at the given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)

/**
 * Get the ship at [shipAt], and use it to transform [x], [y], [z] from ship
 * space into world space, and store the result in [dest]. If there is no ship
 * at the given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)

/**
 * Get the ship at [shipAt], and use it to transform [x], [y], [z] from ship
 * space into world space, and store the result in [dest]. If there is no ship
 * at the given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)

/**
 * Get the ship at [shipAt], and use it to transform [x], [y], [z] from ship
 * space into world space, and store the result in [dest]. If there is no ship
 * at the given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(x, y, z, dest) ?: dest.set(x, y, z)


/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space, and store the result in [pos]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorld(pos: Vector3d): Vector3d =
    getShipManagingPos(pos)?.transformToWorld(pos) ?: pos

/**
 * Get the ship at [shipAtX], [shipAtZ] and use it to transform [pos] from ship
 * space into world space, and store the result in [pos]. If there is no ship at
 * the given position, the untransformed position is the result.
 *
 * @param shipAtX The x-coordinate of the ship in ship space
 * @param shipAtX The z-coordinate of the ship in ship space
 * @param pos The position to transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, pos: Vector3d): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ)?.transformToWorld(pos) ?: pos

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [pos]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param pos The position to transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, pos: Vector3d): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(pos) ?: pos

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [pos]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, pos: Vector3d): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(pos) ?: pos

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [pos]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, pos: Vector3d): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(pos) ?: pos

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [pos]. If there is no ship at the
 * given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform and hold the final result
 *
 * @return [pos]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, pos: Vector3d): Vector3d =
    getShipManagingPos(shipAt)?.transformToWorld(pos) ?: pos


/**
 * Get the ship at [pos] and use it to transform [pos] from ship space into
 * world space, and store the result in [dest]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(pos)?.transformToWorld(pos, dest) ?: dest.set(pos)

/**
 * Get the ship at [shipAtX], [shipAtZ] and use it to transform [pos] from ship
 * space into world space, and store the result in [dest]. If there is no ship
 * at the given position, the untransformed position is the result.
 *
 * @param shipAtX The x-coordinate of the ship in ship space
 * @param shipAtX The z-coordinate of the ship in ship space
 * @param pos The position to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ).transformToWorld(pos, dest)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [dest]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).transformToWorld(pos, dest)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [dest]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).transformToWorld(pos, dest)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [dest]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).transformToWorld(pos, dest)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space, and store the result in [dest]. If there is no ship at the given
 * position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 * @param dest The vector to hold the final result
 *
 * @return [dest]
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).transformToWorld(pos, dest)


/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform.
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorld(pos: Position): Vec3 =
    getShipManagingPos(pos).transformToWorld(pos)

/**
 * Get the ship at [shipAtX], [shipAtZ] and use it to transform [pos] from ship
 * space into world space. If there is no ship at the given position, the
 * untransformed position is the result.
 *
 * @param shipAtX The x-coordinate of the ship in ship space
 * @param shipAtX The z-coordinate of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, pos: Position): Vec3 =
    getShipManagingPos(shipAtX, shipAtZ).transformToWorld(pos)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, pos: Position): Vec3 =
    getShipManagingPos(shipAt).transformToWorld(pos)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, pos: Position): Vec3 =
    getShipManagingPos(shipAt).transformToWorld(pos)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, pos: Position): Vec3 =
    getShipManagingPos(shipAt).transformToWorld(pos)

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vec3] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, pos: Position): Vec3 =
    getShipManagingPos(shipAt).transformToWorld(pos)


/**
 * Get the ship at [pos] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorld(pos: Vec3i): Vector3d =
    transformToWorld(pos.toJOMLd())

/**
 * Get the ship at [shipAtX], [shipAtZ] and use it to transform [pos] from ship
 * space into world space. If there is no ship at the given position, the
 * untransformed position is the result.
 *
 * @param shipAtX The x-coordinate of the ship in ship space
 * @param shipAtX The z-coordinate of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, pos: Vec3i): Vector3d =
    transformToWorldAt(shipAtX, shipAtZ, pos.toJOMLd())

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, pos: Vec3i): Vector3d =
    transformToWorldAt(shipAt, pos.toJOMLd())

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, pos: Vec3i): Vector3d =
    transformToWorldAt(shipAt, pos.toJOMLd())

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed
 * position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, pos: Vec3i): Vector3d =
    transformToWorldAt(shipAt, pos.toJOMLd())

/**
 * Get the ship at [shipAt] and use it to transform [pos] from ship space into
 * world space. If there is no ship at the given position, the untransformed position is the result.
 *
 * @param shipAt The position of the ship in ship space
 * @param pos The position to transform
 *
 * @return A new [Vector3d] containing the result
 */
@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, pos: Vec3i): Vector3d =
    transformToWorldAt(shipAt, pos.toJOMLd())
// endregion

// region Level transform world pos to ships
/**
 * Get all ships with their bounding box at [x], [y], [z], and for each ship
 * transform [x], [y], [z] into their space and add the transformed position
 * to [dest]. If there are no ships at the given position, no positions are
 * added to [dest].
 *
 * @param x The x-coordinate in world space
 * @param y The y-coordinate in world space
 * @param z The z-coordinate in world space
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShips(x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(x, y, z).map { it.transformToShip(x, y, z) }) }


/**
 * Get all ships with their bounding box at [shipAtX], [shipAtY], [shipAtZ], and
 * for each ship transform [x], [y], [z] from world space into their ship space
 * and add the transformed position to [dest]. If there are no ships at the
 * given position, no positions are added to [dest].
 *
 * @param shipAtX The x-coordinate of the ship(s) in world space
 * @param shipAtY The y-coordinate of the ship(s) in world space
 * @param shipAtZ The z-coordinate of the ship(s) in world space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()):  MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(x, y, z) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [x], [y], [z] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(x, y, z) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [x], [y], [z] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(x, y, z) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [x], [y], [z] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param x The x-coordinate to transform
 * @param y The y-coordinate to transform
 * @param z The z-coordinate to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(x, y, z) }) }

/**
 * Get all ships with their bounding box at [pos], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param pos The position of the ship(s) in world space, and the position to
 * transform.
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShips(pos: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(pos).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAtX], [shipAtY], [shipAtZ], and
 * for each ship transform [pos] from world space into their ship space and add
 * the transformed position to [dest]. If there are no ships at the given
 * position, no positions are added to [dest].
 *
 * @param shipAtX The x-coordinate of the ship in world space
 * @param shipAtY The y-coordinate of the ship in world space
 * @param shipAtZ The z-coordinate of the ship in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, pos: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, pos: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, pos: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, pos: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [pos], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform and hold the final result
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShips(pos: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(pos).map { it.transformToShip(pos, Vector3d()) }) }

/**
 * Get all ships with their bounding box at [shipAtX], [shipAtY], [shipAtZ], and
 * for each ship transform [pos] from world space into their ship space and add
 * the transformed position to [dest]. If there are no ships at the given
 * position, no positions are added to [dest].
 *
 * @param shipAtX The x-coordinate of the ship in world space
 * @param shipAtY The y-coordinate of the ship in world space
 * @param shipAtZ The z-coordinate of the ship in world space
 * @param pos The position to transform and hold the final result
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, pos: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(pos, Vector3d()) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform and hold the final result
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, pos: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos, Vector3d()) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform and hold the final result
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, pos: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos, Vector3d()) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform and hold the final result
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, pos: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos, Vector3d()) }) }

/**
 * Get all ships with their bounding box at [pos], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param pos The position of the ship in ship space, and the position to
 * transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShips(pos: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(pos).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAtX], [shipAtY], [shipAtZ], and
 * for each ship transform [pos] from world space into their ship space and add
 * the transformed position to [dest]. If there are no ships at the given
 * position, no positions are added to [dest].
 *
 *
 * @param shipAtX The x-coordinate of the ship(s) in world space
 * @param shipAtY The y-coordinate of the ship(s) in world space
 * @param shipAtZ The z-coordinate of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, pos: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, pos: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, pos: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }

/**
 * Get all ships with their bounding box at [shipAt], and for each ship
 * transform [pos] from world space into their ship space and add the
 * transformed position to [dest]. If there are no ships at the given position,
 * no positions are added to [dest].
 *
 * @param shipAt The position of the ship(s) in world space
 * @param pos The position to transform
 * @param dest The collection to add all the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, pos: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(pos) }) }


// endregion

// region Level transform ship pos to ships intersecting ship aabb
/**
 * Get the ship at [x], [y], [z], and use it to transform [aabb] and [x], [y], [z] from
 * ship space into world space. Then for each ship intersecting [aabb] in world
 * space, transform the world space position into their ship space and add it to
 * [dest]. If there are no ships inside [aabb], no positions are added to
 * [dest].
 *
 * @param x The x-coordinate in ship space
 * @param y The y-coordinate in ship space
 * @param z The z-coordinate in ship space
 * @param aabb The box in ship space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(x: Double, y: Double, z: Double, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(x, y)?.transform
        val worldPos = ship.transformToWorld(x, y, z)
        val worldBox = ship.transformToWorld(aabb, AABBd())
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos, Vector3d()) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] and [aabb] from ship space into
 * world space. Then for each ship intersecting [aabb] in world space, transform
 * the world space position into their ship space and add it to [dest]. If there
 * are no ships inside [aabb], no positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param aabb The box in ship space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Position, aabb: AABBdc, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos)
        val worldBox = ship.transformToWorld(aabb, AABBd())
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. Then for each ship intersecting [aabb], transform the world
 * space position into their ship space and add it to [dest]. If there are no
 * ships inside [aabb], no positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param aabb The box in world space to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Vector3dc, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos, Vector3d())
        val worldBox = ship.transformToWorld(aabb, AABBd())
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos, Vector3d()) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. Then for each ship intersecting [aabb], transform the world
 * space position into their ship space and add it to [dest]. If there are no
 * ships inside [aabb], no positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param aabb The box in world space to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Vec3i, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos)
        val worldBox = ship.transformToWorld(aabb, AABBd())
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos, Vector3d()) })
    }

/**
 * Get the ship at [x], [y], [z], and use it to transform [x], [y], [z] from
 * ship space into world space. Then for each ship intersecting the [AABBd]
 * centered at [x], [y], [z] and with a radius of [radius], transform the world
 * space position into their ship space and add it to [dest]. If there are no
 * ships inside the AABB, no positions are added to [dest].
 *
 * @param x The x-coordinate in ship space
 * @param y The y-coordinate in ship space
 * @param z The z-coordinate in ship space
 * @param radius The radius of the [AABBd] to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@GameTickOnly
fun Level?.transformToNearbyShips(x: Double, y: Double, z: Double, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(x, z)?.transform
        val worldPos = ship.transformToWorld(x, y, z)
        val worldBox = ship.transformToWorld(aabbWithRadius(x, y, z, radius))
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos, Vector3d()) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. Then for each ship intersecting the [AABBd] centered at [pos]
 * and with a radius of [radius], transform the world space position into their
 * ship space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param radius The radius of the [AABBd] to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Position, radius: Double, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos)
        val worldBox = ship.transformToWorld(aabbWithRadius(pos, radius))
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. Then for each ship intersecting the [AABBd] centered at [pos]
 * and with a radius of [radius], transform the world space position into their
 * ship space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param radius The radius of the [AABBd] to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Vector3dc, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos, Vector3d())
        val worldBox = ship.transformToWorld(aabbWithRadius(pos, radius))
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos) })
    }

/**
 * Get the ship at [pos], and use it to transform [pos] from ship space into
 * world space. Then for each ship intersecting the [AABBd] centered at [pos]
 * and with a radius of [radius], transform the world space position into their
 * ship space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position of the ship in ship space
 * @param radius The radius of the [AABBd] to check for intersecting ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformToNearbyShips(pos: Vec3i, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        val ship = getShipManagingPos(pos)?.transform
        val worldPos = ship.transformToWorld(pos)
        val worldBox = ship.transformToWorld(aabbWithRadius(pos, radius))
        c.addAll(getShipsIntersecting(worldBox).map { it.transformToShip(worldPos) })
    }
// endregion

// region Level transform world pos to ships intersecting world aabb
/**
 * For each ship intersecting [aabb] in world space, transform [x], [y], [z]
 * from world space into their ship space and add it to [dest]. If there are no
 * ships inside [aabb], no positions are added to [dest].
 *
 * @param x The x-coordinate in world space
 * @param y The y-coordinate in world space
 * @param z The z-coordinate in world space
 * @param aabb The box in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(x: Double, y: Double, z: Double, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(x, y, z) })
    }

/**
 * For each ship intersecting [aabb] in world space, transform [pos] from world
 * space into their ship space and add it to [dest]. If there are no ships
 * inside [aabb], no positions are added to [dest].
 *
 * @param pos The position in world space
 * @param aabb The box in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Position, aabb: AABBdc, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(pos) })
    }

/**
 * For each ship intersecting [aabb] in world space, transform [pos] from world
 * space into their ship space and add it to [dest]. If there are no ships
 * inside [aabb], no positions are added to [dest].
 *
 * @param pos The position in world space
 * @param aabb The box in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Vector3dc, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(pos, Vector3d()) })
    }


/**
 * For each ship intersecting [aabb] in world space, transform [pos] from world
 * space into their ship space and add it to [dest]. If there are no ships
 * inside [aabb], no positions are added to [dest].
 *
 * @param pos The position in world space
 * @param aabb The box in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Vec3i, aabb: AABBdc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(pos) })
    }

/**
 * For each ship intersecting the [AABBdc] centered at [x], [y], [z] and with a
 * radius of [radius] in world space, transform [x], [y], [z] from world space
 * into their ship space and add it to [dest]. If there are no ships inside the
 * AABB, no positions are added to [dest].
 *
 * @param x The x-coordinate in world space
 * @param y The y-coordinate in world space
 * @param z The z-coordinate in world space
 * @param radius The radius of the AABB in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(x: Double, y: Double, z: Double, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabbWithRadius(x, y, z, radius)).map { it.transformToShip(x, y, z) })
    }

/**
 * For each ship intersecting the [AABBdc] centered at [pos] and with a radius
 * of [radius] in world space, transform [pos] from world space into their ship
 * space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position in world space
 * @param radius The radius of the AABB in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Position, radius: Double, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabbWithRadius(pos, radius)).map { it.transformToShip(pos) })
    }

/**
 * For each ship intersecting the [AABBdc] centered at [pos] and with a radius
 * of [radius] in world space, transform [pos] from world space into their ship
 * space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position in world space
 * @param radius The radius of the AABB in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Vector3dc, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabbWithRadius(pos, radius)).map { it.transformToShip(pos, Vector3d()) })
    }


/**
 * For each ship intersecting the [AABBdc] centered at [pos] and with a radius
 * of [radius] in world space, transform [pos] from world space into their ship
 * space and add it to [dest]. If there are no ships inside the AABB, no
 * positions are added to [dest].
 *
 * @param pos The position in world space
 * @param radius The radius of the AABB in world space to check for ships
 * @param dest The collection to add the transformed positions to
 *
 * @return [dest]
 *
 * @see getShipsIntersecting
 */
@JvmOverloads
@GameTickOnly
fun Level?.transformWorldToNearbyShips(pos: Vec3i, radius: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c ->
        c.addAll(getShipsIntersecting(aabbWithRadius(pos, radius)).map { it.transformToShip(pos) })
    }
// endregion


// region Level rotate ship dir to world
@JvmOverloads
@GameTickOnly
fun Level?.rotateToWorld(shipAtX: Double, shipAtZ: Double, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ).rotateToWorld(x, y, z, dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToWorld(shipAt: Position, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(x, y, z, dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vector3dc, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(x, y, z, dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vec3i, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(x, y, z, dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToWorld(shipAt: ChunkPos, x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(x, y, z, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAtX: Double, shipAtZ: Double, dir: Position): Vec3 =
    getShipManagingPos(shipAtX, shipAtZ).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Position, dir: Position): Vec3 =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vector3dc, dir: Position): Vec3 =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vec3i, dir: Position): Vec3 =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: ChunkPos, dir: Position): Vec3 =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAtX: Double, shipAtZ: Double, dir: Vector3d): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Position, dir: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vector3dc, dir: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vec3i, dir: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: ChunkPos, dir: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir)

@GameTickOnly
fun Level?.rotateToWorld(shipAtX: Double, shipAtZ: Double, dir: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAtX, shipAtZ).rotateToWorld(dir, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Position, dir: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vector3dc, dir: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vec3i, dir: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAt: ChunkPos, dir: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingPos(shipAt).rotateToWorld(dir, dest)

@GameTickOnly
fun Level?.rotateToWorld(shipAtX: Double, shipAtZ: Double, dir: Vec3i): Vector3d =
    rotateToWorld(shipAtX, shipAtZ, dir.toJOMLd())

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Position, dir: Vec3i): Vector3d =
    rotateToWorld(shipAt, dir.toJOMLd())

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vector3dc, dir: Vec3i): Vector3d =
    rotateToWorld(shipAt, dir.toJOMLd())

@GameTickOnly
fun Level?.rotateToWorld(shipAt: Vec3i, dir: Vec3i): Vector3d =
    rotateToWorld(shipAt, dir.toJOMLd())

@GameTickOnly
fun Level?.rotateToWorld(shipAt: ChunkPos, dir: Vec3i): Vector3d =
    rotateToWorld(shipAt, dir.toJOMLd())
// endregion

// region Level rotate world dir to ships
@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAtX: Double, shipAtY: Double, shipAtZ: Double, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.rotateToShip(x, y, z) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Position, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(x, y, z) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vector3dc, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(x, y, z) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vec3i, x: Double, y: Double, z: Double, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(x, y, z) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAtX: Double, shipAtY: Double, shipAtZ: Double, dir: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.rotateToShip(dir) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Position, dir: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vector3dc, dir: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vec3i, dir: Position, dest: MutableCollection<Vec3> = mutableListOf()): MutableCollection<Vec3> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAtX: Double, shipAtY: Double, shipAtZ: Double, dir: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.rotateToShip(dir, Vector3d()) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Position, dir: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir, Vector3d()) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vector3dc, dir: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir, Vector3d()) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vec3i, dir: Vector3dc, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.rotateToShip(dir, Vector3d()) }) }

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAtX: Double, shipAtY: Double, shipAtZ: Double, dir: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    rotateToShips(shipAtX, shipAtY, shipAtZ, dir.toJOMLd(), dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Position, dir: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    rotateToShips(shipAt, dir.toJOMLd(), dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vector3dc, dir: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    rotateToShips(shipAt, dir.toJOMLd(), dest)

@JvmOverloads
@GameTickOnly
fun Level?.rotateToShips(shipAt: Vec3i, dir: Vec3i, dest: MutableCollection<Vector3d> = mutableListOf()): MutableCollection<Vector3d> =
    rotateToShips(shipAt, dir.toJOMLd(), dest)
// endregion

// region Level rotate ship dir to ships intersecting ship aabb

// endregion

// region Level rotate world dir to ships intersecting world aabb

// endregion

// region Level transform ship aabb to world
@GameTickOnly
fun Level?.transformToWorld(aabb: AABBd): AABBd =
    getShipManagingPos(aabb.center).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldEP(aabb: AABBd): AABBd =
    getShipInside(aabb).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, aabb: AABBd): AABBd =
    getShipManagingPos(shipAtX, shipAtZ).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, aabb: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, aabb: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, aabb: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, aabb: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb)


@GameTickOnly
fun Level?.transformToWorld(aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(aabb.center).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldEP(aabb: AABBdc, dest: AABBd): AABBd =
    getShipInside(aabb).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(shipAtX, shipAtZ).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb, dest)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, aabb: AABBdc, dest: AABBd): AABBd =
    getShipManagingPos(shipAt).transformToWorld(aabb, dest)


@GameTickOnly
fun Level?.transformToWorld(aabb: AABB): AABB =
    getShipManagingPos(aabb.center).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldEP(aabb: AABB): AABB =
    getShipInside(aabb).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAtX: Double, shipAtZ: Double, aabb: AABB): AABB =
    getShipManagingPos(shipAtX, shipAtZ).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Position, aabb: AABB): AABB =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vector3dc, aabb: AABB): AABB =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: Vec3i, aabb: AABB): AABB =
    getShipManagingPos(shipAt).transformToWorld(aabb)

@GameTickOnly
fun Level?.transformToWorldAt(shipAt: ChunkPos, aabb: AABB): AABB =
    getShipManagingPos(shipAt).transformToWorld(aabb)
// endregion

// region Level transform world aabb to ships
@GameTickOnly
fun Level?.transformToShips(aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShipsAtCenter(aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(aabb.center).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, aabb: AABBdc, dest: MutableCollection<AABBd>): MutableCollection<AABBd> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb, AABBd()) }) }

@GameTickOnly
fun Level?.transformToShips(aabb: AABB, dest: MutableCollection<AABB>):  MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(aabb).map { it.transformToShip(aabb) }) }

@GameTickOnly
fun Level?.transformToShipsAtCenter(aabb: AABB, dest: MutableCollection<AABB>): MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(aabb.center).map { it.transformToShip(aabb) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAtX: Double, shipAtY: Double, shipAtZ: Double, aabb: AABB, dest: MutableCollection<AABB>): MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAtX, shipAtY, shipAtZ).map { it.transformToShip(aabb) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Position, aabb: AABB, dest: MutableCollection<AABB>): MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vector3dc, aabb: AABB, dest: MutableCollection<AABB>): MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb) }) }

@GameTickOnly
fun Level?.transformToShipsAt(shipAt: Vec3i, aabb: AABB, dest: MutableCollection<AABB>): MutableCollection<AABB> =
    dest.also { c -> c.addAll(getShipsIntersecting(shipAt).map { it.transformToShip(aabb) }) }
// endregion

// region Level distance stuff
@GameTickOnly
fun Level?.distanceSquared(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double {
    var inWorldX1 = x1
    var inWorldY1 = y1
    var inWorldZ1 = z1
    var inWorldX2 = x2
    var inWorldY2 = y2
    var inWorldZ2 = z2

    val ship1 = getShipManagingPos(x1, z1)
    val ship2 = getShipManagingPos(x2, z2)

    // Do this transform manually to avoid allocation
    if (ship1 != ship2) {
        ship1?.shipToWorld?.transformPositionInline(x1, y1, z1) { x, y, z ->
            inWorldX1 = x
            inWorldY1 = y
            inWorldZ1 = z
        }
        ship2?.shipToWorld?.transformPositionInline(x2, y2, z2) { x, y, z ->
            inWorldX2 = x
            inWorldY2 = y
            inWorldZ2 = z
        }
    }

    val dx = inWorldX2 - inWorldX1
    val dy = inWorldY2 - inWorldY1
    val dz = inWorldZ2 - inWorldZ1

    return dx * dx + dy * dy + dz * dz
}

@GameTickOnly
fun Level?.distanceSquared(v1: Position, v2: Position): Double =
    distanceSquared(v1.x(), v1.y(), v1.z(), v2.x(), v2.y(), v2.z())

@GameTickOnly
fun Level?.distanceSquared(v: Position, x: Double, y: Double, z: Double): Double =
    distanceSquared(v.x(), v.y(), v.z(), x, y, z)

@GameTickOnly
fun Level?.distanceSquared(v1: Vector3dc, v2: Vector3dc): Double =
    distanceSquared(v1.x(), v1.y(), v1.z(), v2.x(), v2.y(), v2.z())

@GameTickOnly
fun Level?.distanceSquared(v1: Vec3i, v2: Vec3i): Double =
    distanceSquared(v1.x.toDouble(), v1.y.toDouble(), v1.z.toDouble(),
        v2.x.toDouble(), v2.y.toDouble(), v2.z.toDouble())

@GameTickOnly
fun Level?.distanceSquared(v: Vec3i, x: Double, y: Double, z: Double): Double =
    distanceSquared(v.x.toDouble(), v.y.toDouble(), v.z.toDouble(), x, y, z)


@GameTickOnly
fun Level?.distance(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double =
    sqrt(distanceSquared(x1, y1, z1, x2, y2, z2))

@GameTickOnly
fun Level?.distance(v1: Position, v2: Position): Double =
    sqrt(distanceSquared(v1, v2))

@GameTickOnly
fun Level?.distance(v1: Vector3dc, v2: Vector3dc): Double =
    sqrt(distanceSquared(v1, v2))

@GameTickOnly
fun Level?.distance(v1: Vec3i, v2: Vec3i): Double =
    sqrt(distanceSquared(v1, v2))

@GameTickOnly
fun Level?.distanceToCenterSquared(v: Vec3i, x: Double, y: Double, z: Double): Double =
    distanceSquared(v.x.toDouble() + 0.5, v.y.toDouble() + 0.5, v.z.toDouble() + 0.5, x, y, z)

@GameTickOnly
fun Level?.distanceToCenterSquared(v1: Vec3i, v2: Position): Double =
    distanceToCenterSquared(v1, v2.x(), v2.y(), v2.z())

/**
 * Variant of [Vec3.closerThan] including ships.
 */
@GameTickOnly
fun Level?.closerThan(v1: Position, v2: Position, distance: Double): Boolean =
    distanceSquared(v1, v2) < distance.squared()

/**
 * Variant of [Vec3i.closerThan] including ships
 */
@GameTickOnly
fun Level?.closerThan(v1: Vec3i, v2: Vec3i, distance: Double): Boolean =
    distanceSquared(v1, v2) < distance.squared()

/**
 * Variant of [Vec3i.closerToCenterThan] including ships
 */
@GameTickOnly
fun Level?.closerToCenterThan(v1: Vec3i, x2: Double, y2: Double, z2: Double, distance: Double): Boolean =
    distanceToCenterSquared(v1, x2, y2, z2) < distance.squared()

/**
 * Variant of [Vec3i.closerToCenterThan] including ships
 */
@GameTickOnly
fun Level?.closerToCenterThan(v1: Vec3i, v2: Position, distance: Double): Boolean =
    distanceToCenterSquared(v1, v2) < distance.squared()
// endregion

// region ServerLevel / MinecraftServer extensions
@GameTickOnly
val MinecraftServer?.shipWorldNullable: VsiServerShipWorld?
    get() = (this as IShipObjectWorldServerProvider?)?.shipObjectWorld

@GameTickOnly
val ServerLevel?.shipWorldNullable: VsiServerShipWorld?
    get() = (this as IShipObjectWorldServerProvider?)?.shipObjectWorld

@GameTickOnly
val ServerLevel?.shipWorld: VsiServerShipWorld
    get() = shipWorldNullable ?: error("no shipWorld for this server level: ${this?.javaClass?.simpleName ?: "null"}")

@GameTickOnly
val MinecraftServer?.shipWorld: VsiServerShipWorld
    get() = shipWorldNullable ?: error("no shipWorld for this server: ${this?.javaClass?.simpleName ?: "null"}")

val MinecraftServer?.vsPipeline
    get() = (this as IShipObjectWorldServerProvider?)?.vsPipeline

val ServerLevel?.vsPipeline
    get() = (this as IShipObjectWorldServerProvider?)?.vsPipeline

@GameTickOnly val ServerLevel?.allShips get() = this?.shipWorld?.allShips?.dimension(this)
@GameTickOnly val ServerLevel?.loadedShips get() = this?.shipWorld?.loadedShips?.dimension(this)
@GameTickOnly val ServerLevel?.unloadedShips get() = this?.shipWorld?.unloadedShips?.dimension(this)

@GameTickOnly val ServerLevel?.allBodies get() = this?.shipWorld?.allBodies?.dimension(this)
@GameTickOnly val ServerLevel?.loadedBodies get() = this?.shipWorld?.loadedBodies?.dimension(this)
@GameTickOnly val ServerLevel?.unloadedBodies get() = this?.shipWorld?.unloadedBodies?.dimension(this)

/**
 * Returns a [VsiQueryableShipData] which you can use to query all ships, regardless of dimension.
 * If you need all ships filtered by dimension, use [allShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val ServerLevel?.allShipsGlobal get() = this?.shipWorld?.allShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query unloaded ships, regardless of dimension.
 * If you need unloaded ships filtered by dimension, use [unloadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val ServerLevel?.unloadedShipsGlobal get() = this?.shipWorld?.unloadedShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query loaded ships, regardless of dimension.
 * If you need loaded ships filtered by dimension, use [loadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val ServerLevel?.loadedShipsGlobal get() = this?.shipWorld?.loadedShips

/**
 * Returns a [QueryableVsBodyData] which you can use to query all bodies, regardless of dimension.
 * If you need all bodies filtered by dimension, use [allBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val ServerLevel?.allBodiesGlobal get() = this?.shipWorld?.allBodies
/**
 * Returns a [QueryableVsBodyData] which you can use to query unloaded bodies, regardless of dimension.
 * If you need unloaded bodies filtered by dimension, use [unloadedBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val ServerLevel?.unloadedBodiesGlobal get() = this?.shipWorld?.unloadedBodies

/**
 * Returns a [QueryableVsBodyData] which you can use to query loaded bodies, regardless of dimension.
 * If you need loaded bodies filtered by dimension, use [loadedBodies]
 */
@GameTickOnly val ServerLevel?.loadedBodiesGlobal get() = this?.shipWorld?.loadedBodies

@GameTickOnly val MinecraftServer?.allShips get() = this?.shipWorld?.allShips
@GameTickOnly val MinecraftServer?.loadedShips get() = this?.shipWorld?.loadedShips
@GameTickOnly val MinecraftServer?.unloadedShips get() = this?.shipWorld?.unloadedShips

@GameTickOnly val MinecraftServer?.allBodies get() = this?.shipWorld?.allBodies
@GameTickOnly val MinecraftServer?.loadedBodies get() = this?.shipWorld?.loadedBodies
@GameTickOnly val MinecraftServer?.unloadedBodies get() = this?.shipWorld?.unloadedBodies

@GameTickOnly
@JvmOverloads
fun MinecraftServer.executeIf(condition: () -> Boolean, toExecute: Runnable, timeout: Double = 600.0) {
    val registeredAtTick = this.tickCount
    vsCore.tickEndEvent.on { ev, handler ->
        if (ev.world == this.shipWorld) {
            if (condition()) {
                toExecute.run()
                handler.unregister()
            } else if (this.tickCount - registeredAtTick > timeout) {
                LoggerFactory.getLogger("VS2").info("executeIf timed out after $timeout ticks, forcing execution")
                toExecute.run()
                handler.unregister()
            }
        }
    }
}

/**
 * Get the [ServerLevel] corresponding to this [dimensionId], or null if none.
 */
fun MinecraftServer.getLevel(dimensionId: DimensionId): ServerLevel? =
    getResourceKey(dimensionId)?.let { getLevel(it) }

/**
 * Get a [ServerShip] by the given id in this dimension.
 *
 * @see ServerLevel.allShips
 */
@GameTickOnly
fun ServerLevel?.getShipById(shipId: ShipId) =
    this?.allShips?.getById(shipId)

/**
 * Get a [LoadedServerShip] by the given id in this dimension.
 *
 * @see loadedShips
 */
@GameTickOnly
fun ServerLevel?.getLoadedShipById(shipId: ShipId) =
    loadedShips?.getById(shipId)

/**
 * Get a [ServerShip] by the given id.
 *
 * @see allShipsGlobal
 */
@GameTickOnly
fun ServerLevel?.getShipByIdGlobal(shipId: ShipId) =
    allShipsGlobal?.getById(shipId)

/**
 * Get a [LoadedServerShip] by the given id.
 *
 * @see ServerLevel.loadedShipsGlobal
 */
@GameTickOnly
fun ServerLevel?.getLoadedShipByIdGlobal(shipId: ShipId) =
    loadedShipsGlobal?.getById(shipId)

/**
 * Get a [ServerShip] by the given id.
 *
 * @see MinecraftServer.allShips
 */
@GameTickOnly
fun MinecraftServer?.getShipByIdGlobal(shipId: ShipId) =
    allShips?.getById(shipId)

/**
 * Get a [LoadedServerShip] by the given id.
 *
 * @see MinecraftServer.loadedShips
 */
@GameTickOnly
fun MinecraftServer?.getLoadedShipByIdGlobal(shipId: ShipId) =
    loadedShips?.getById(shipId)

/**
 *
 */
@GameTickOnly
fun ServerLevel?.forAllShips(cb: Consumer<ServerShip>) =
    allShips?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forLoadedShips(cb: Consumer<LoadedServerShip>) =
    loadedShips?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forAllBodies(cb: Consumer<ServerVsBody>) =
    allBodies?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forLoadedBodies(cb: Consumer<LoadedServerVsBody>) =
    loadedBodies?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forAllShipsGlobal(cb: Consumer<ServerShip>) =
    allShipsGlobal?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forLoadedShipsGlobal(cb: Consumer<LoadedServerShip>) =
    loadedShipsGlobal?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forAllBodiesGlobal(cb: Consumer<ServerVsBody>) =
    allBodiesGlobal?.forEach(cb)

@GameTickOnly
fun ServerLevel?.forLoadedBodiesGlobal(cb: Consumer<LoadedServerVsBody>) =
    loadedBodiesGlobal?.forEach(cb)

@GameTickOnly
fun MinecraftServer?.forAllShips(cb: Consumer<ServerShip>) =
    allShips?.forEach(cb)

@GameTickOnly
fun MinecraftServer?.forLoadedShips(cb: Consumer<LoadedServerShip>) =
    loadedShips?.forEach(cb)

@GameTickOnly
fun MinecraftServer?.forAllBodies(cb: Consumer<ServerVsBody>) =
    allBodies?.forEach(cb)

@GameTickOnly
fun MinecraftServer?.forLoadedBodies(cb: Consumer<LoadedServerVsBody>) =
    loadedBodies?.forEach(cb)


@GameTickOnly
fun ServerLevel?.getShipManagingPos(chunkX: Int, chunkZ: Int) =
    getShipManagingPosImpl(this, chunkX, chunkZ) as ServerShip?

@GameTickOnly
fun ServerLevel?.getShipManagingPos(blockPos: Vec3i) =
    getShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

@GameTickOnly
fun ServerLevel?.getShipManagingPos(pos: Vector3dc) =
    getShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getShipManagingPos(pos: Position) =
    getShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getShipManagingPos(posX: Double, posZ: Double) =
    getShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getShipManagingPos(chunkPos: ChunkPos) =
    getShipManagingPos(chunkPos.x, chunkPos.z)

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getLoadedShipManagingPosImpl(this, chunkX, chunkZ) as LoadedServerShip?

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(pos: Position) =
    getLoadedShipManagingPos(pos.x().toInt() shr 4, pos.z().toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(posX: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

@GameTickOnly
fun ServerLevel?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

@GameTickOnly
fun ServerLevel?.getLoadedBodiesIntersecting(aabb: AABB?): Iterable<LoadedServerVsBody> =
    getLoadedBodiesIntersecting(aabb?.toJOML())

@GameTickOnly
fun ServerLevel?.getLoadedBodiesIntersecting(aabb: AABBdc?): Iterable<LoadedServerVsBody> =
    if (aabb == null) emptyList() else this?.loadedBodies?.getIntersecting(aabb, dimensionId) ?: emptyList()

@GameTickOnly
fun ServerLevel?.getLoadedBodiesInside(aabb: AABB?): Iterable<LoadedServerVsBody> =
    getLoadedBodiesInside(aabb?.toJOML())

@GameTickOnly
fun ServerLevel?.getLoadedBodiesInside(aabb: AABBdc?): Iterable<LoadedServerVsBody> =
    if (aabb == null) emptyList() else this?.loadedBodies?.getInside(aabb, dimensionId) ?: emptyList()

@GameTickOnly
fun ServerLevel?.getLoadedBodiesContaining(aabb: AABB?): Iterable<LoadedServerVsBody> =
    getLoadedBodiesContaining(aabb?.toJOML())

@GameTickOnly
fun ServerLevel?.getLoadedBodiesContaining(aabb: AABBdc?): Iterable<LoadedServerVsBody> =
    if (aabb == null) emptyList() else this?.loadedBodies?.getContaining(aabb, dimensionId) ?: emptyList()


@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, chunkX: Int, chunkZ: Int) =
    this?.getLevel(dimensionId).getShipManagingPos(chunkX, chunkZ)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, blockPos: Vec3i) =
    this?.getLevel(dimensionId).getShipManagingPos(blockPos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, pos: Vector3dc) =
    this?.getLevel(dimensionId).getShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, pos: Position) =
    this?.getLevel(dimensionId).getShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, posX: Double, posZ: Double) =
    this?.getLevel(dimensionId).getShipManagingPos(posX, posZ)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(dimensionId: DimensionId, chunkPos: ChunkPos) =
    this?.getLevel(dimensionId).getShipManagingPos(chunkPos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, chunkX: Int, chunkZ: Int) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(chunkX, chunkZ)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, blockPos: Vec3i) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(blockPos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, pos: Vector3dc) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, pos: Position) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, posX: Double, posZ: Double) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(posX, posZ)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(dimensionId: DimensionId, chunkPos: ChunkPos) =
    this?.getLevel(dimensionId).getLoadedShipManagingPos(chunkPos)



@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, chunkX: Int, chunkZ: Int) =
    this?.getLevel(levelKey).getShipManagingPos(chunkX, chunkZ)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, blockPos: Vec3i) =
    this?.getLevel(levelKey).getShipManagingPos(blockPos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, pos: Vector3dc) =
    this?.getLevel(levelKey).getShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, pos: Position) =
    this?.getLevel(levelKey).getShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, posX: Double, posZ: Double) =
    this?.getLevel(levelKey).getShipManagingPos(posX, posZ)

@GameTickOnly
fun MinecraftServer?.getShipManagingPos(levelKey: ResourceKey<Level>, chunkPos: ChunkPos) =
    this?.getLevel(levelKey).getShipManagingPos(chunkPos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, chunkX: Int, chunkZ: Int) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(chunkX, chunkZ)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, blockPos: Vec3i) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(blockPos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, pos: Vector3dc) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, pos: Position) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(pos)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, posX: Double, posZ: Double) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(posX, posZ)

@GameTickOnly
fun MinecraftServer?.getLoadedShipManagingPos(levelKey: ResourceKey<Level>, chunkPos: ChunkPos) =
    this?.getLevel(levelKey).getLoadedShipManagingPos(chunkPos)
// endregion

// region ClientLevel / Minecraft extensions
/**
 * Returns the [VsiClientShipWorld] associated with this [ClientLevel]. Will be
 * null if the player is not logged in to a world.
 */
@GameTickOnly
val ClientLevel?.shipWorldNullable: VsiClientShipWorld?
    get() = (this as IShipObjectWorldClientProvider?)?.shipObjectWorld

/**
 * Returns the [VsiClientShipWorld] associated with this [Minecraft]. Will be
 * null if the player is not logged in to a world.
 */
@GameTickOnly
val Minecraft?.shipWorldNullable: VsiClientShipWorld?
    get() = (this as IShipObjectWorldClientProvider?)?.shipObjectWorld

/**
 * Returns the [VsiClientShipWorld] associated with this [ClientLevel] if it
 * is not null, or throws an error if it is.
 *
 * @see shipWorldNullable
 */
@GameTickOnly
val ClientLevel?.shipWorld: VsiClientShipWorld
    get() = shipWorldNullable ?: error("no shipWorld for this client level: ${this?.javaClass?.simpleName ?: "null"}")

/**
 * Returns the [VsiClientShipWorld] associated with this [Minecraft] if it
 * is not null, or throws an error if it is.
 *
 * @see shipWorldNullable
 */
@GameTickOnly
val Minecraft?.shipWorld: VsiClientShipWorld
    get() = shipWorldNullable ?: error("no shipWorld for this minecraft: ${this?.javaClass?.simpleName ?: "null"}")

/**
 * Returns a [VsiQueryableShipData] containing all sh
 */
@Deprecated("Same as loadedShips, use that instead.", ReplaceWith("loadedShips", "org.valkyrienskies.mod.api.loadedShips"))
@GameTickOnly val ClientLevel?.allShips get() = this?.shipWorld?.allShips?.dimension(this)
@GameTickOnly val ClientLevel?.loadedShips get() = this?.shipWorld?.loadedShips?.dimension(this)
@GameTickOnly val ClientLevel?.unloadedShips get() = this?.shipWorld?.unloadedShips?.dimension(this)

@GameTickOnly val ClientLevel?.allBodies get() = this?.shipWorld?.allBodies?.dimension(this)
@GameTickOnly val ClientLevel?.unloadedBodies get() = this?.shipWorld?.unloadedBodies?.dimension(this)

/**
 * Returns a [VsiQueryableShipData] which you can use to query all ships, regardless of dimension.
 * If you need all ships filtered by dimension, use [allShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@Deprecated("Same as loadedShipsGlobal, use that instead.", ReplaceWith("loadedShipsGlobal", "org.valkyrienskies.mod.api.loadedShipsGlobal"))
@GameTickOnly val ClientLevel?.allShipsGlobal get() = this?.shipWorld?.allShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query unloaded ships, regardless of dimension.
 * If you need unloaded ships filtered by dimension, use [unloadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val ClientLevel?.unloadedShipsGlobal get() = this?.shipWorld?.unloadedShips
/**
 * Returns a [VsiQueryableShipData] which you can use to query loaded ships, regardless of dimension.
 * If you need loaded ships filtered by dimension, use [loadedShips].
 *
 * @see VsiQueryableShipData.getByDimension
 */
@GameTickOnly val ClientLevel?.loadedShipsGlobal get() = this?.shipWorld?.loadedShips

/**
 * Returns a [QueryableVsBodyData] which you can use to query all bodies, regardless of dimension.
 * If you need all bodies filtered by dimension, use [allBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val ClientLevel?.allBodiesGlobal get() = this?.shipWorld?.allBodies
/**
 * Returns a [QueryableVsBodyData] which you can use to query unloaded bodies, regardless of dimension.
 * If you need unloaded bodies filtered by dimension, use [unloadedBodies]
 *
 * @see QueryableVsBodyData.getByDimension
 */
@GameTickOnly val ClientLevel?.unloadedBodiesGlobal get() = this?.shipWorld?.unloadedBodies

@Deprecated("Same as loadedShips, use that instead.", ReplaceWith("loadedShips", "org.valkyrienskies.mod.api.loadedShips"))
@GameTickOnly val Minecraft?.allShips get() = this.shipWorld.allShips
@GameTickOnly val Minecraft?.unloadedShips get() = this.shipWorld.unloadedShips
@GameTickOnly val Minecraft?.loadedShips get() = this.shipWorld.loadedShips

@GameTickOnly val Minecraft?.allBodies get() = this.shipWorld.allBodies
@GameTickOnly val Minecraft?.unloadedBodies get() = this.shipWorld.unloadedBodies


@GameTickOnly
fun ClientLevel?.getLoadedShipById(shipId: ShipId) =
    loadedShips?.getById(shipId)

@GameTickOnly
fun ClientLevel?.getLoadedShipByIdGlobal(shipId: ShipId) =
    loadedShipsGlobal?.getById(shipId)

@GameTickOnly
fun Minecraft?.getLoadedShipById(shipId: ShipId) =
    loadedShips.getById(shipId)

@GameTickOnly
fun ClientLevel?.forLoadedShips(cb: Consumer<ClientShip>) =
    loadedShips?.forEach(cb)

@GameTickOnly
fun ClientLevel?.forAllBodies(cb: Consumer<ClientVsBody>) =
    allBodies?.forEach(cb)

@GameTickOnly
fun ClientLevel?.forLoadedShipsGlobal(cb: Consumer<ClientShip>) =
    loadedShipsGlobal?.forEach(cb)

@GameTickOnly
fun ClientLevel?.forAllBodiesGlobal(cb: Consumer<ClientVsBody>) =
    allBodiesGlobal?.forEach(cb)

@GameTickOnly
fun Minecraft?.forLoadedShips(cb: Consumer<ClientShip>) =
    loadedShips.forEach(cb)

@GameTickOnly
fun Minecraft?.forAllBodies(cb: Consumer<ClientVsBody>) =
    allBodies.forEach(cb)

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    getLoadedShipManagingPosImpl(this, chunkX, chunkZ) as ClientShip?

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(blockPos: Vec3i) =
    getLoadedShipManagingPos(blockPos.x shr 4, blockPos.z shr 4)

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(pos: Vector3dc) =
    getLoadedShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(pos: Position) =
    getLoadedShipManagingPos(pos.x(), pos.z())

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(posX: Double, posZ: Double) =
    getLoadedShipManagingPos(posX.toInt() shr 4, posZ.toInt() shr 4)

@GameTickOnly
fun ClientLevel?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    getLoadedShipManagingPos(chunkPos.x, chunkPos.z)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(chunkX: Int, chunkZ: Int) =
    this?.level.getLoadedShipManagingPos(chunkX, chunkZ)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(blockPos: Vec3i) =
    this?.level.getLoadedShipManagingPos(blockPos)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(pos: Vector3dc) =
    this?.level.getLoadedShipManagingPos(pos)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(pos: Position) =
    this?.level.getLoadedShipManagingPos(pos)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(posX: Double, posZ: Double) =
    this?.level.getLoadedShipManagingPos(posX, posZ)

@GameTickOnly
fun Minecraft?.getLoadedShipManagingPos(chunkPos: ChunkPos) =
    this?.level.getLoadedShipManagingPos(chunkPos.x, chunkPos.z)
// endregion

// region ClientLevel / Minecraft transformRenderToWorld

// endregion

// region Ship extensions
/**
 * The vanilla [StructureStart]s stored in this [Ship]'s chunks, i.e. the structures whose
 * metadata was carried onto the ship during assembly. Only loaded chunks are consulted.
 */
fun Ship?.getStructureStarts(level: ServerLevel): List<StructureStart> {
    if (this == null) return emptyList()
    val starts = ArrayList<StructureStart>()
    activeChunksSet.forEach { chunkX, chunkZ ->
        val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ) ?: return@forEach
        starts.addAll(chunk.allStarts.values)
    }
    return starts
}

/**
 * Will attempt to rename the ServerShip to the newSlug,
 * but if an existing ship is found with that slug it will
 * append a number like `-1` to the slug to make them unique.
 * Not technically required, slugs _can_ be duplicated, but
 * highly recommended.
 */
@GameTickOnly
fun ServerShip.safeRenameTo(level: ServerLevel, newSlug: String) {
    var newSlug = newSlug
    var count = 0
    level.allShips?.forEach {
        if (it.slug?.startsWith(newSlug) ?: false) {
            val newCount: Int = if (it.slug!!.length < newSlug.length + 1)
                1
            else {
                val suffix = it.slug!!.substring(newSlug.length + 1)
                if (suffix.toIntOrNull() != null) suffix.toInt() + 1 else 0
            }

            if (newCount > count)
                count = newCount
        }
    }

    if (count != 0)
        newSlug += "-$count"

    this.slug = newSlug
}

@GameTickOnly
@JvmOverloads
fun ClientShip?.transformRenderToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.renderTransform.transformToWorld(x, y, z, dest)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(pos: Position): Vec3 =
    this?.renderTransform.transformToWorld(pos)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(pos: Vector3d): Vector3d =
    this?.renderTransform.transformToWorld(pos)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.renderTransform.transformToWorld(pos, dest)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(pos: Vec3i): Vector3d =
    this?.renderTransform.transformToWorld(pos)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(aabb: AABBd): AABBd =
    this?.renderTransform.transformToWorld(aabb)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(aabb: AABBdc, dest: AABBd): AABBd =
    this?.renderTransform.transformToWorld(aabb, dest)

@GameTickOnly
fun ClientShip?.transformRenderToWorld(aabb: AABB): AABB =
    this?.renderTransform.transformToWorld(aabb)

@GameTickOnly
@JvmOverloads
fun ClientShip?.transformRenderToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.renderTransform.transformToShip(x, y, z, dest)

@GameTickOnly
fun ClientShip?.transformRenderToShip(pos: Position): Vec3 =
    this?.renderTransform.transformToShip(pos)

@GameTickOnly
fun ClientShip?.transformRenderToShip(pos: Vector3d): Vector3d =
    this?.renderTransform.transformToShip(pos)

@GameTickOnly
fun ClientShip?.transformRenderToShip(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.renderTransform.transformToShip(pos, dest)

@GameTickOnly
fun ClientShip?.transformRenderToShip(pos: Vec3i): Vector3d =
    this?.renderTransform.transformToShip(pos)

@GameTickOnly
fun ClientShip?.transformRenderToShip(aabb: AABBd): AABBd =
    this?.renderTransform.transformToShip(aabb)

@GameTickOnly
fun ClientShip?.transformRenderToShip(aabb: AABBdc, dest: AABBd): AABBd =
    this?.renderTransform.transformToShip(aabb, dest)

@GameTickOnly
fun ClientShip?.transformRenderToShip(aabb: AABB): AABB =
    this?.renderTransform.transformToShip(aabb)

@GameTickOnly
@JvmOverloads
fun ClientShip?.rotateRenderToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.renderTransform.rotateToWorld(x, y, z, dest)

@GameTickOnly
fun ClientShip?.rotateRenderToWorld(dir: Position): Vec3 =
    this?.renderTransform.rotateToWorld(dir)

@GameTickOnly
fun ClientShip?.rotateRenderToWorld(dir: Vector3d): Vector3d =
    this?.renderTransform.rotateToWorld(dir)

@GameTickOnly
fun ClientShip?.rotateRenderToWorld(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.renderTransform.rotateToWorld(dir, dest)

@GameTickOnly
fun ClientShip?.rotateRenderToWorld(dir: Vec3i): Vector3d =
    this?.renderTransform.rotateToWorld(dir)

@GameTickOnly
@JvmOverloads
fun ClientShip?.rotateRenderToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.renderTransform.rotateToShip(x, y, z, dest)

@GameTickOnly
fun ClientShip?.rotateRenderToShip(dir: Position): Vec3 =
    this?.renderTransform.rotateToShip(dir)

@GameTickOnly
fun ClientShip?.rotateRenderToShip(dir: Vector3d): Vector3d =
    this?.renderTransform.rotateToShip(dir)

@GameTickOnly
fun ClientShip?.rotateRenderToShip(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.renderTransform.rotateToShip(dir, dest)

@GameTickOnly
fun ClientShip?.rotateRenderToShip(dir: Vec3i): Vector3d =
    this?.renderTransform.rotateToShip(dir)

@JvmOverloads
fun Ship?.transformToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.transform.transformToWorld(x, y, z, dest)

fun Ship?.transformToWorld(pos: Position): Vec3 =
    this?.transform.transformToWorld(pos)

fun Ship?.transformToWorld(pos: Vector3d): Vector3d =
    this?.transform.transformToWorld(pos)

fun Ship?.transformToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.transformToWorld(pos, dest)

fun Ship?.transformToWorld(pos: Vec3i): Vector3d =
    this?.transform.transformToWorld(pos)

fun Ship?.transformToWorld(aabb: AABBd): AABBd =
    this?.transform.transformToWorld(aabb)

fun Ship?.transformToWorld(aabb: AABBdc, dest: AABBd): AABBd =
    this?.transform.transformToWorld(aabb, dest)

fun Ship?.transformToWorld(aabb: AABB): AABB =
    this?.transform.transformToWorld(aabb)

@JvmOverloads
fun Ship?.transformToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.transform.transformToShip(x, y, z, dest)

fun Ship?.transformToShip(pos: Position): Vec3 =
    this?.transform.transformToShip(pos)

fun Ship?.transformToShip(pos: Vector3d): Vector3d =
    this?.transform.transformToShip(pos)

fun Ship?.transformToShip(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.transformToShip(pos, dest)

fun Ship?.transformToShip(pos: Vec3i): Vector3d =
    this?.transform.transformToShip(pos)

fun Ship?.transformToShip(aabb: AABBd): AABBd =
    this?.transform.transformToShip(aabb)

fun Ship?.transformToShip(aabb: AABBdc, dest: AABBd): AABBd =
    this?.transform.transformToShip(aabb, dest)

fun Ship?.transformToShip(aabb: AABB): AABB =
    this?.transform.transformToShip(aabb)

@JvmOverloads
fun Ship?.rotateToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.transform.rotateToWorld(x, y, z, dest)

fun Ship?.rotateToWorld(dir: Position): Vec3 =
    this?.transform.rotateToWorld(dir)

fun Ship?.rotateToWorld(dir: Vector3d): Vector3d =
    this?.transform.rotateToWorld(dir)

fun Ship?.rotateToWorld(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.rotateToWorld(dir, dest)

fun Ship?.rotateToWorld(dir: Vec3i): Vector3d =
    this?.transform.rotateToWorld(dir)

@JvmOverloads
fun Ship?.rotateToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.transform.rotateToShip(x, y, z, dest)

fun Ship?.rotateToShip(dir: Position): Vec3 =
    this?.transform.rotateToShip(dir)

fun Ship?.rotateToShip(dir: Vector3d): Vector3d =
    this?.transform.rotateToShip(dir)

fun Ship?.rotateToShip(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.rotateToShip(dir, dest)

fun Ship?.rotateToShip(dir: Vec3i): Vector3d =
    this?.transform.rotateToShip(dir)
// endregion

// region BodyTransform / ShipTransform extensions
@JvmOverloads
fun BodyTransform?.transformToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.toWorld?.transformPosition(dest.set(x, y, z)) ?: dest.set(x, y, z)

fun BodyTransform?.transformToWorld(pos: Position): Vec3 =
    this?.toWorld?.transformPosition(pos) ?: pos.vec3()

fun BodyTransform?.transformToWorld(pos: Vector3d): Vector3d =
    this?.toWorld?.transformPosition(pos) ?: pos

fun BodyTransform?.transformToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.toWorld?.transformPosition(pos, dest) ?: dest.set(pos)

fun BodyTransform?.transformToWorld(pos: Vec3i): Vector3d =
    this?.toWorld?.transformPosition(pos.toJOMLd()) ?: pos.toJOMLd()

fun BodyTransform?.transformToWorld(aabb: AABBd): AABBd =
    this?.toWorld?.let { aabb.transform(it) } ?: aabb

fun BodyTransform?.transformToWorld(aabb: AABBdc, dest: AABBd): AABBd =
    this?.toWorld?.let { aabb.transform(it, dest) } ?: dest.set(aabb)

fun BodyTransform?.transformToWorld(aabb: AABB): AABB =
    this?.toWorld?.let { aabb.transform(it) } ?: aabb

@JvmOverloads
fun BodyTransform?.transformToModel(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.toModel?.transformPosition(dest.set(x, y, z)) ?: dest.set(x, y, z)

fun BodyTransform?.transformToModel(pos: Position): Vec3 =
    this?.toModel?.transformPosition(pos) ?: pos.vec3()

fun BodyTransform?.transformToModel(pos: Vector3d): Vector3d =
    this?.toModel?.transformPosition(pos) ?: pos

fun BodyTransform?.transformToModel(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.toModel?.transformPosition(pos, dest) ?: dest.set(pos)

fun BodyTransform?.transformToModel(pos: Vec3i): Vector3d =
    this?.toModel?.transformPosition(pos.toJOMLd()) ?: pos.toJOMLd()

fun BodyTransform?.transformToModel(aabb: AABBd): AABBd =
    this?.toModel?.let { aabb.transform(it) } ?: aabb

fun BodyTransform?.transformToModel(aabb: AABBdc, dest: AABBd): AABBd =
    this?.toModel?.let { aabb.transform(it, dest) } ?: dest.set(aabb)

fun BodyTransform?.transformToModel(aabb: AABB): AABB =
    this?.toModel?.let { aabb.transform(it) } ?: aabb

/** Alias for [transformToModel] */
@JvmOverloads
fun ShipTransform?.transformToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this.transformToModel(x, y, z, dest)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(pos: Position): Vec3 = this.transformToModel(pos)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(pos: Vector3d): Vector3d = this.transformToModel(pos)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(pos: Vector3dc, dest: Vector3d): Vector3d = this.transformToModel(pos, dest)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(pos: Vec3i): Vector3d = this.transformToModel(pos)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(aabb: AABBd): AABBd = this.transformToModel(aabb)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(aabb: AABBdc, dest: AABBd): AABBd = this.transformToModel(aabb, dest)

/** Alias for [transformToModel] */
fun ShipTransform?.transformToShip(aabb: AABB): AABB =  this.transformToModel(aabb)

@JvmOverloads
fun BodyTransform?.rotateToWorld(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.rotation?.transform(dest.set(x, y, z)) ?: dest.set(x, y, z)

fun BodyTransform?.rotateToWorld(dir: Position): Vec3 =
    this?.rotation?.transform(dir) ?: dir.vec3()

fun BodyTransform?.rotateToWorld(dir: Vector3d): Vector3d =
    this?.rotation?.transform(dir) ?: dir

fun BodyTransform?.rotateToWorld(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.rotation?.transform(dir, dest) ?: dest.set(dir)

fun BodyTransform?.rotateToWorld(dir: Vec3i): Vector3d =
    this?.rotation?.transform(dir.toJOMLd()) ?: dir.toJOMLd()

@JvmOverloads
fun BodyTransform?.rotateToModel(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this?.rotation?.transformInverse(dest.set(x, y, z)) ?: dest.set(x, y, z)

fun BodyTransform?.rotateToModel(dir: Position): Vec3 =
    this?.rotation?.transformInverse(dir) ?: dir.vec3()

fun BodyTransform?.rotateToModel(dir: Vector3d): Vector3d =
    this?.rotation?.transformInverse(dir) ?: dir

fun BodyTransform?.rotateToModel(dir: Vector3dc, dest: Vector3d): Vector3d =
    this?.rotation?.transformInverse(dir, dest) ?: dest.set(dir)

fun BodyTransform?.rotateToModel(dir: Vec3i): Vector3d =
    this?.rotation?.transformInverse(dir.toJOMLd()) ?: dir.toJOMLd()

/** Alias for [rotateToModel] */
@JvmOverloads
fun ShipTransform?.rotateToShip(x: Double, y: Double, z: Double, dest: Vector3d = Vector3d()): Vector3d =
    this.rotateToModel(x, y, z, dest)

/** Alias for [rotateToModel] */
fun ShipTransform?.rotateToShip(dir: Position): Vec3 = this.rotateToModel(dir)

/** Alias for [rotateToModel] */
fun ShipTransform?.rotateToShip(dir: Vector3d): Vector3d = this.rotateToModel(dir)

/** Alias for [rotateToModel] */
fun ShipTransform?.rotateToShip(dir: Vector3dc, dest: Vector3d): Vector3d = this.rotateToModel(dir, dest)

/** Alias for [rotateToModel] */
fun ShipTransform?.rotateToShip(dir: Vec3i): Vector3d = this.rotateToModel(dir)
// endregion

// region joml to mc conversions
/**
 * Converts a [Vector3ic] to a [Vec3i].
 *
 * @return a new [Vec3i] with x, y, and z components matching this.
 */
fun Vector3ic.toMinecraft() = Vec3i(x(), y(), z())

/**
 * Converts a [Vector3dc] to a [Vec3].
 *
 * @return a new [Vec3] with x, y, and z components matching this.
 */
fun Vector3dc.toMinecraft() = Vec3(x(), y(), z())
fun Vector3dc.toBlockPos() = BlockPos(x().toInt(), y().toInt(), z().toInt())
fun Vector3dc.toPosContaining() = BlockPos.containing(x(), y(), z())


fun Vector2fc.toMinecraft() = Vec2(x(), y())

/**
 * Converts an [AABBdc] to an [AABB].
 *
 * @return a new [AABB] with minX, minY, minZ, maxX, maxY, and maxZ components
 * matching this.
 */
fun AABBdc.toMinecraft() = AABB(minX(), minY(), minZ(), maxX(), maxY(), maxZ())

fun Vector2ic.toChunkPos() = ChunkPos(x(), y())
// endregion

// region mc to joml conversions
fun Vec3i.toJOML() = Vector3i(x, y, z)
fun Vec3i.toJOMLd() = Vector3d(x.toDouble(), y.toDouble(), z.toDouble())
fun Vec3i.toJOMLf() = Vector3f(x.toFloat(), y.toFloat(), z.toFloat())
fun Vec3.toJOML() = Vector3d(x, y, z)

fun Vec2.toJOML() = Vector2f(x, y)

fun ChunkPos.toJOML() = Vector2i(x, z)
fun BlockPos.toJOML() = Vector3i(x, y, z)

/**
 * Converts an [AABB] to an [AABBd].
 *
 * @return a new [AABBd] with minX, minY, minZ, maxX, maxY, and maxZ components
 * matching this.
 */
fun AABB.toJOML() = AABBd(minX, minY, minZ, maxX, maxY, maxZ)

fun Position.toJOML() = Vector3d(x(), y(), z())
// endregion

// region joml extensions
/**
 * Sets the x, y, and z components to match the supplied vector [v].
 *
 * @return this
 */
fun Vector3i.set(v: Vec3i) = also { x = v.x; y = v.y; z = v.z }

/**
 * Sets the x, y, and z components to match the supplied vector [v].
 *
 * @return this
 */
fun Vector3d.set(v: Vec3i) = also {
    x = v.x.toDouble()
    y = v.y.toDouble()
    z = v.z.toDouble()
}

/**
 * Sets the x, y, and z components to match the supplied vector [v].
 *
 * @return this
 */
fun Vector3d.set(v: Position) = also { x = v.x(); y = v.y(); z = v.z() }

fun Vector3dc.toInt() = Vector3i(this.x().toInt(), this.y().toInt(), this.z().toInt())

/**
 * Sets the x, y, and z components to match the supplied vector [v].
 *
 * @return this
 */
fun Vector3f.set(v: Vec3i) = also {
    x = v.x.toFloat()
    y = v.y.toFloat()
    z = v.z.toFloat()
}

fun Vector2f.set(v: Vec2) = also { x = v.x; y = v.y }

fun Vector2i.set(pos: ChunkPos) = also { x = pos.x; y = pos.z }


/**
 * Sets the minX, minY, minZ, maxX, maxY, and maxZ components to match the
 * supplied aabb [v].
 *
 * @return this
 */
fun AABBd.set(v: AABB) = also {
    minX = v.minX
    minY = v.minY
    minZ = v.minZ
    maxX = v.maxX
    maxY = v.maxY
    maxZ = v.maxZ
}

val AABBdc.center: Vector3d get() = center(Vector3d())

/**
 * Calls the consumer [f] for every (integer) position in the AABBic.
 *
 * This function is expensive, don't call it too often.
 */
fun AABBic.forEach(f: IntTernaryConsumer) {
    for (x in this.minX()..this.maxX()) {
        for (y in this.minY()..this.maxY()) {
            for (z in this.minZ()..this.maxZ()) {
                f.accept(x, y, z)
            }
        }
    }
}

fun Matrix4dc.toFloat(): Matrix4fc = Matrix4f().set(this)

fun Matrix4d.mul(m: Matrix4fc): Matrix4d = mul(m, this)

fun Matrix4dc.transform(v: Vector4f) = v.also {
    it.set(
        (m00() * v.x() + m01() * v.y() + m02() * v.z() + m03() * v.w()).toFloat(),
        (m10() * v.x() + m11() * v.y() + m12() * v.z() + m13() * v.w()).toFloat(),
        (m20() * v.x() + m21() * v.y() + m22() * v.z() + m23() * v.w()).toFloat(),
        (m30() * v.x() + m31() * v.y() + m32() * v.z() + m33() * v.w()).toFloat()
    )
}

@JvmOverloads
fun Matrix4dc.transformDirection(v: Vec3i, dest: Vector3d = Vector3d()): Vector3d =
    transformDirection(dest.set(v.x.toDouble(), v.y.toDouble(), v.z.toDouble()))

@JvmOverloads
fun Matrix4dc.transformDirection(dir: Direction, dest: Vector3d = Vector3d()) = transformDirection(dir.normal, dest)

/**
 * Transforms the position [v] by this.
 *
 * @return a new [Vec3] representing the transformed position
 *
 * @see Matrix4dc.transformPosition
 */
fun Matrix4dc.transformPosition(v: Position): Vec3 {
    transformPositionInline(v.x(), v.y(), v.z()) { x, y, z ->
        return Vec3(x, y, z)
    }
}

fun Quaterniondc.toFloat(): Quaternionfc = Quaternionf(x(), y(), z(), w())

fun Quaterniondc.transform(v: Position): Vec3 {
    transformInline(v.x(), v.y(), v.z()) { x, y, z ->
        return Vec3(x, y, z)
    }
}

fun Quaterniondc.transformInverse(v: Position): Vec3 {
    transformInverseInline(v.x(), v.y(), v.z()) { x, y, z ->
        return Vec3(x, y, z)
    }
}
// endregion

// region mc extensions
fun PoseStack.multiply(modelTransform: Matrix4dc, normalTransform: Quaterniondc) = also {
    val last = last()

    val newPose = Matrix4d().set(last.pose()).mul(modelTransform)
    val newNormal = last.normal().mul(Matrix3f().set(normalTransform))

    last.pose().set(newPose)
    last.normal().set(newNormal)
}

fun PoseStack.multiply(modelTransform: Matrix4dc) = also {
    val last = last()
    val modelTransformF = modelTransform.toFloat()
    val newPose: Matrix4fc = Matrix4f(last.pose()).mul(modelTransformF)
    last.pose().set(newPose)
}

fun Vec3i.toDouble() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
fun Vec3.toInt() = Vec3i(x.toInt(), y.toInt(), z.toInt())
fun Vec3.toContaining(): BlockPos = BlockPos.containing(this)

@GameTickOnly fun Vec3.closerThan(level: Level, v: Position, distance: Double) = level.closerThan(this, v, distance)
@GameTickOnly fun Vec3.distanceTo(level: Level, v: Position) = level.distance(this, v)
@GameTickOnly fun Vec3.distanceToSqr(level: Level, v: Position) = level.distanceSquared(this, v)
@GameTickOnly fun Vec3.distanceToSqr(level: Level, x: Double, y: Double, z: Double) = level.distanceSquared(this, x, y, z)

@GameTickOnly fun Vec3i.closerThan(level: Level, v: Vec3i, distance: Double) = level.closerThan(this, v, distance)
@GameTickOnly fun Vec3i.closerToCenterThan(level: Level, v: Position, distance: Double) = level.closerToCenterThan(this, v, distance)
@GameTickOnly fun Vec3i.distSqr(level: Level, v: Vec3i) = level.distanceSquared(this, v)
@GameTickOnly fun Vec3i.distToCenterSqr(level: Level, v: Position) = level.distanceToCenterSquared(this, v)
@GameTickOnly fun Vec3i.distToCenterSqr(level: Level, x: Double, y: Double, z: Double) = level.distanceToCenterSquared(this, x, y, z)
@GameTickOnly fun Vec3i.distToLowCornerSqr(level: Level, x: Double, y: Double, z: Double) = level.distanceSquared(this, x, y, z)


fun Position.vec3() = Vec3(x(), y(), z())

fun AABB.transform(m: Matrix4dc): AABB {
    val dx = maxX - minX
    val dy = maxY - minY
    val dz = maxZ - minZ
    var xN = Double.POSITIVE_INFINITY
    var yN = Double.POSITIVE_INFINITY
    var zN = Double.POSITIVE_INFINITY
    var xP = Double.NEGATIVE_INFINITY
    var yP = Double.NEGATIVE_INFINITY
    var zP = Double.NEGATIVE_INFINITY
    for (i in 0..<8) {
        val x = minX + (i and 1) * dx
        val y = minY + ((i shr 1) and 1) * dy
        val z = minZ + ((i shr 2) and 1) * dz
        val tx = m.m00() * x + m.m10() * y + m.m20() * z + m.m30()
        val ty = m.m01() * x + m.m11() * y + m.m21() * z + m.m31()
        val tz = m.m02() * x + m.m12() * y + m.m22() * z + m.m32()
        xN = kotlin.math.min(tx, xN)
        yN = kotlin.math.min(ty, yN)
        zN = kotlin.math.min(tz, zN)
        xP = kotlin.math.max(tx, xP)
        yP = kotlin.math.max(ty, yP)
        zP = kotlin.math.max(tz, zP)
    }
    return AABB(xN, yN, zN, xP, yP, zP)
}
// endregion

// region private utils
/**
 * Transform a position without allocating any intermediate objects
 */
@OptIn(ExperimentalContracts::class)
private inline fun <T> Matrix4dc.transformPositionInline(
    x: Double,
    y: Double,
    z: Double,
    transformed: (Double, Double, Double) -> T
): T {
    contract {
        callsInPlace(transformed, InvocationKind.EXACTLY_ONCE)
    }
    return transformed(
        m00() * x + m10() * y + m20() * z + m30(),
        m01() * x + m11() * y + m21() * z + m31(),
        m02() * x + m12() * y + m22() * z + m32()
    )
}

@OptIn(ExperimentalContracts::class)
private inline fun <T> Quaterniondc.transformInline(
    x: Double,
    y: Double,
    z: Double,
    transformed: (Double, Double, Double) -> T
): T {
    contract {
        callsInPlace(transformed, InvocationKind.EXACTLY_ONCE)
    }

    val qx = this.x()
    val qy = this.y()
    val qz = this.z()
    val qw = this.w()

    val num1 = qx * 2.0
    val num2 = qy * 2.0
    val num3 = qz * 2.0

    val num4 = qx * num1
    val num5 = qy * num2
    val num6 = qz * num3
    val num7 = qx * num2
    val num8 = qx * num3
    val num9 = qy * num3
    val num10 = qw * num1
    val num11 = qw * num2
    val num12 = qw * num3

    return transformed(
        (1.0 - (num5 + num6)) * x + (num7 - num12) * y + (num8 + num11) * z,
        (num7 + num12) * x + (1.0 - (num4 + num6)) * y + (num9 - num10) * z,
        (num8 - num11) * x + (num9 + num10) * y + (1.0 - (num4 + num5)) * z
    )
}

@OptIn(ExperimentalContracts::class)
private inline fun <T> Quaterniondc.transformInverseInline(
    x: Double,
    y: Double,
    z: Double,
    transformed: (Double, Double, Double) -> T
): T {
    contract {
        callsInPlace(transformed, InvocationKind.EXACTLY_ONCE)
    }

    val qx = x()
    val qy = y()
    val qz = z()
    val qw = w()

    val num1 = qx * 2.0
    val num2 = qy * 2.0
    val num3 = qz * 2.0

    val num4 = qx * num1
    val num5 = qy * num2
    val num6 = qz * num3
    val num7 = qx * num2
    val num8 = qx * num3
    val num9 = qy * num3
    val num10 = qw * num1
    val num11 = qw * num2
    val num12 = qw * num3

    return transformed(
        (1.0 - (num5 + num6)) * x + (num7 + num12) * y + (num8 - num11) * z,
        (num7 - num12) * x + (1.0 - (num4 + num6)) * y + (num9 + num10) * z,
        (num8 + num11) * x + (num9 - num10) * y + (1.0 - (num4 + num5)) * z
    )
}

@GameTickOnly
private fun getLoadedShipManagingPosImpl(level: Level?, chunkX: Int, chunkZ: Int): LoadedShip? {
    level ?: return null
    val sw = level.shipWorldNullable ?: return null
    val dim = level.dimensionId
    return if (sw.isChunkInShipyard(chunkX, chunkZ, dim))
        sw.loadedShips.getByChunkPos(chunkX, chunkZ, dim)
    else null
}

@GameTickOnly
private fun getShipManagingPosImpl(level: Level?, chunkX: Int, chunkZ: Int): Ship? {
    level ?: return null
    val sw = level.shipWorldNullable ?: return null
    val dim = level.dimensionId
    return if (sw.isChunkInShipyard(chunkX, chunkZ, dim))
        sw.allShips.getByChunkPos(chunkX, chunkZ, dim)
    else null
}

private fun Double.squared() = this * this
// endregion

// region legacy/deprecated
/**
 * Convenience function for
 * `entity.level().getShipManagingBlock(entity.position())`.
 *
 * @see getShipManagingBlock
 */
@GameTickOnly
@Deprecated("Redundant", ReplaceWith("getShipManaging()", "org.valkyrienskies.mod.api.getShipManaging"))
fun Entity?.getShipManagingEntity(): Ship? =
    this?.level()?.getShipManagingPos(position())


@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isPosInShipyard(blockX, blockZ)", "org.valkyrienskies.mod.api.isPosInShipyard"))
fun Level?.isBlockInShipyard(blockX: Int, blockY: Int, blockZ: Int): Boolean =
    isBlockInShipyard(blockX, blockZ)

@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isPosInShipyard(blockX, blockZ)", "org.valkyrienskies.mod.api.isPosInShipyard"))
fun Level?.isBlockInShipyard(blockX: Int, blockZ: Int): Boolean =
    isChunkInShipyard(blockX shr 4, blockZ shr 4)

@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isPosInShipyard(x, z)", "org.valkyrienskies.mod.api.isPosInShipyard"))
fun Level?.isBlockInShipyard(x: Double, z: Double): Boolean =
    isChunkInShipyard(x.toInt() shr 4, z.toInt() shr 4)

@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isPosInShipyard(pos)", "org.valkyrienskies.mod.api.isPosInShipyard"))
fun Level?.isBlockInShipyard(pos: Vec3i): Boolean =
    isBlockInShipyard(pos.x, pos.z)

@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isPosInShipyard(pos)", "org.valkyrienskies.mod.api.isPosInShipyard"))
fun Level?.isBlockInShipyard(pos: Position): Boolean =
    isBlockInShipyard(pos.x().toInt(), pos.y().toInt())

@GameTickOnly
@Deprecated("Redundant", ReplaceWith("isChunkPosInShipyard(chunkX, chunkZ)", "org.valkyrienskies.mod.api.isChunkPosInShipyard"))
fun Level?.isChunkInShipyard(chunkX: Int, chunkZ: Int): Boolean =
    this != null && this.shipWorld.isChunkInShipyard(chunkX, chunkZ, dimensionId)

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(x, z)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingChunk(chunkX: Int, chunkZ: Int): Ship? =
    vsApi.getShipManagingChunk(this, chunkX, chunkZ)

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(pos)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingChunk(pos: ChunkPos?): Ship? =
    pos?.let { getShipManagingChunk(pos.x, pos.z) }

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(x, z)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingBlock(x: Int, y: Int, z: Int): Ship? =
    getShipManagingChunk(x shr 4, z shr 4)

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(pos)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingBlock(pos: BlockPos?): Ship? =
    pos?.let { getShipManagingBlock(pos.x, pos.y, pos.z) }

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(x, z)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingBlock(x: Double, y: Double, z: Double): Ship? =
    getShipManagingBlock(x.toInt(), y.toInt(), z.toInt())

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(v)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingBlock(v: Vector3dc?): Ship? =
    v?.let { getShipManagingBlock(v.x(), v.y(), v.z()) }

@Deprecated("Redundant", ReplaceWith("getShipManagingPos(v)", "org.valkyrienskies.mod.api.getShipManagingPos"))
fun Level?.getShipManagingBlock(v: Position?): Ship? =
    v?.let { getShipManagingBlock(v.x(), v.y(), v.z()) }
/**
 * If both endpoints of the given [aabb] are in the same ship, transform them
 * to the world and return the new AABB. Otherwise, leaves it untouched.
 */
@Deprecated("Redundant", ReplaceWith("transformToWorld(aabb, dest)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.toWorld(aabb: AABBdc, dest: AABBd): AABBd {
    val ship1 = getShipManagingBlock(aabb.minX(), aabb.minY(), aabb.minZ())
        ?: return dest.set(aabb)
    val ship2 = getShipManagingBlock(aabb.maxX(), aabb.maxY(), aabb.maxZ())
        ?: return dest.set(aabb)

    // if both endpoints of the aabb are in the same ship, do the transform
    if (ship1.id == ship2.id) {
        return aabb.transform(ship1.shipToWorld, dest)
    }

    return dest.set(aabb)
}

@Deprecated("Redundant", ReplaceWith("transformToWorld(aabb)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.toWorld(aabb: AABBd) =
    toWorld(aabb, aabb)

@Deprecated("Redundant", ReplaceWith("transformToWorld(aabb)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.toWorld(aabb: AABB): AABB =
    toWorld(aabb.toJOML()).toMinecraft()

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.positionToWorld(pos: Vec3): Vec3 =
    getShipManagingBlock(pos).positionToWorld(pos)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.positionToWorld(pos: Vector3d): Vector3d =
    positionToWorld(pos, pos)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos, dest)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Level?.positionToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    getShipManagingBlock(pos).positionToWorld(pos, dest)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Ship?.positionToWorld(pos: Vec3): Vec3 =
    this?.transform.positionToWorld(pos)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))

fun Ship?.positionToWorld(pos: Vector3d): Vector3d =
    positionToWorld(pos, pos)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos, dest)", "org.valkyrienskies.mod.api.transformToWorld"))
fun Ship?.positionToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.positionToWorld(pos, dest)

@Deprecated("Redundant", ReplaceWith("transformToShip(pos)", "org.valkyrienskies.mod.api.transformToShip"))
fun Ship?.positionToShip(pos: Vec3): Vec3 =
    this?.transform.positionToShip(pos)

@Deprecated("Redundant", ReplaceWith("transformToShip(pos)", "org.valkyrienskies.mod.api.transformToShip"))
fun Ship?.positionToShip(pos: Vector3d): Vector3d =
    positionToShip(pos, pos)

@Deprecated("Redundant", ReplaceWith("transformToShip(pos, dest)", "org.valkyrienskies.mod.api.transformToShip"))
fun Ship?.positionToShip(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.transform.positionToShip(pos, dest)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))
fun ShipTransform?.positionToWorld(pos: Vec3): Vec3 =
    this?.shipToWorld?.transformPosition(pos) ?: pos

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos)", "org.valkyrienskies.mod.api.transformToWorld"))
fun ShipTransform?.positionToWorld(pos: Vector3d): Vector3d =
    positionToWorld(pos, pos)

@Deprecated("Redundant", ReplaceWith("transformToWorld(pos, dest)", "org.valkyrienskies.mod.api.transformToWorld"))
fun ShipTransform?.positionToWorld(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.shipToWorld?.transformPosition(pos, dest) ?: dest.set(pos)

@Deprecated("Redundant", ReplaceWith("transformToShip(pos)", "org.valkyrienskies.mod.api.transformToShip"))
fun ShipTransform?.positionToShip(pos: Vec3): Vec3 =
    this?.worldToShip?.transformPosition(pos) ?: pos

@Deprecated("Redundant", ReplaceWith("transformToShip(pos)", "org.valkyrienskies.mod.api.transformToShip"))
fun ShipTransform?.positionToShip(pos: Vector3d): Vector3d =
    positionToShip(pos, pos)

@Deprecated("Redundant", ReplaceWith("transformToShip(pos, dest)", "org.valkyrienskies.mod.api.transformToShip"))
fun ShipTransform?.positionToShip(pos: Vector3dc, dest: Vector3d): Vector3d =
    this?.worldToShip?.transformPosition(pos, dest) ?: dest.set(pos)

/**
 * Transforms the given world position x/y/z into the ship space of all ships whose AABBs contain x/y/z
 */
@Deprecated("Redundant", ReplaceWith("transformToShips(x, y, z)", "org.valkyrienskies.mod.api.transformToShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double): Iterable<Vector3d> =
    positionToNearbyShips(x, y, z, null)

/**
 * Transforms the given world position into the ship space of all ships whose AABB intersects [aabb]
 */
@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabb)", "org.valkyrienskies.mod.api.transformToShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double, aabb: AABBdc?): Iterable<Vector3d> {
    if (this == null) return emptyList()
    val list = mutableListOf<Vector3d>()
    positionToNearbyShips(x, y, z, aabb) { transformedX, transformedY, transformedZ ->
        list.add(Vector3d(transformedX, transformedY, transformedZ))
    }
    return list
}

@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabbRadiues)", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double, aabbRadius: Double): Iterable<Vector3d> =
    positionToNearbyShips(x, y, z, aabbWithRadius(x, y, z, aabbRadius))

@Deprecated("Redundant", ReplaceWith("transformToShips(x, y, z).forEach { v -> cb.accept(v.x, v.y, v.z) }", "org.valkyrienskies.mod.api.transformToShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShips(x, y, z, null, cb::accept)

@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabb).forEach { v -> cb.accept(v.x, v.y, v.z) }", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double, aabb: AABBdc?, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShips(x, y, z, aabb, cb::accept)

@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabbRadius).forEach { v -> cb.accept(v.x, v.y, v.z) }", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShips(x: Double, y: Double, z: Double, aabbRadius: Double, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShips(x, y, z, aabbWithRadius(x, y, z, aabbRadius), cb)

@Deprecated("Redundant", ReplaceWith("listOf(Vector3d(x, y, z)) + transformToShips(x, y, z)", "org.valkyrienskies.mod.api.transformToShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double): Iterable<Vector3d> =
    listOf(Vector3d(x, y, z)) + positionToNearbyShips(x, y, z)

@Deprecated("Redundant", ReplaceWith("listOf(Vector3d(x, y, z)) + transformToNearbyShips(x, y, z, aabb)", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double, aabb: AABBdc?): Iterable<Vector3d> =
    listOf(Vector3d(x, y, z)) + positionToNearbyShips(x, y, z, aabb)

@Deprecated("Redundant", ReplaceWith("listOf(Vector3d(x, y, z)) + transformToNearbyShips(x, y, z, aabbRadius)", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double, aabbRadius: Double): Iterable<Vector3d> =
    positionToNearbyShipsAndWorld(x, y, z, aabbWithRadius(x, y, z, aabbRadius))

@Deprecated("Redundant", ReplaceWith("transformToShips(x, y, z).forEach { v -> cb.accept(v.x, v.y, v.z) }; cb.accept(x, y, z)", "org.valkyrienskies.mod.api.transformToShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShipsAndWorld(x, y, z, null, cb::accept)

@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabb).forEach { v -> cb.accept(v.x, v.y, v.z) }; cb.accept(x, y, z)", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double, aabb: AABBdc?, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShipsAndWorld(x, y, z, aabb, cb::accept)

@Deprecated("Redundant", ReplaceWith("transformToNearbyShips(x, y, z, aabbRadius).forEach { v -> cb.accept(v.x, v.y, v.z) }; cb.accept(x, y, z)", "org.valkyrienskies.mod.api.transformToNearbyShips"))
fun Level?.positionToNearbyShipsAndWorld(x: Double, y: Double, z: Double, aabbRadius: Double, cb: DoubleTernaryConsumer): Unit =
    positionToNearbyShipsAndWorld(x, y, z, aabbWithRadius(x, y, z, aabbRadius), cb)

private inline fun Level?.positionToNearbyShipsAndWorld(
    x: Double,
    y: Double,
    z: Double,
    aabb: AABBdc?,
    cb: (Double, Double, Double) -> Unit
) {
    cb(x, y, z)
    positionToNearbyShips(x, y, z, aabb, cb)
}

/**
 * Gets all ships intersecting [aabb] (or x, y, z if [aabb] is null), then
 * transforms the position x, y, z to their respective ship spaces
 * and calls [cb] with the transformed positions.
 */
private inline fun Level?.positionToNearbyShips(
    x: Double,
    y: Double,
    z: Double,
    aabb: AABBdc?,
    cb: (Double, Double, Double) -> Unit
) {
    val queryAabb = aabb ?: AABBd(x, y, z, x, y, z)
    val localQueryAabb = AABBd()

    for (ship in getShipsIntersecting(queryAabb)) {
        queryAabb.transform(ship.worldToShip, localQueryAabb)
        if (!EntityShipCollisionUtils.mayShipIntersectLocalAabb(ship, localQueryAabb)) {
            continue
        }
        ship.worldToShip.transformPositionInline(x, y, z, cb)
    }
}

@Deprecated("Redundant", ReplaceWith("toMinecraft()", "org.valkyrienskies.mod.api.toMinecraft"))
fun Vector3ic.toBlockPos() = BlockPos(x(), y(), z())
// endregion
