package org.valkyrienskies.mod.common

import net.minecraft.core.BlockPos
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.levelgen.Heightmap.Types
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.world.clipIncludeShips
import org.valkyrienskies.mod.common.util.ShipShadows
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.common.util.transformPosition

object CompatUtil {
    // Same method is repeated several times with different argument types, as nearly all of our compat code is in Java
    // which lacks type conversion sugar of Kotlin. This makes for cleaner code in mixins themselves because we avoid
    // many usages of VectorConversionUtilsKt just to deal with JOML types used in VS.

    /** Presentation only: convert via world space using both ships' poses for this frame. */
    fun toRenderSpaceOf(level: Level?, position: Vec3, targetShip: Ship?): Vec3 {
        val source = level.getShipManagingPos(position)
        if (source == targetShip) return position
        val result = position.toJOML()
        ((source as? ClientShip)?.renderTransform ?: source?.transform)?.shipToWorld?.transformPosition(result)
        ((targetShip as? ClientShip)?.renderTransform ?: targetShip?.transform)?.worldToShip?.transformPosition(result)
        return result.toMinecraft()
    }

    fun toRenderSpaceOf(level: Level?, position: Vec3, target: BlockPos): Vec3 =
        toRenderSpaceOf(level, position, level.getShipManagingPos(target))

    /**
     * Transform an arbitrary position to shipspace of a set ship.
     * This method handles coordinates in worldspace, shipspace of other ships and shipspace of the same ship.
     */
    @JvmOverloads
    fun toSameSpaceAs(level: Level?, position: Vector3dc, targetShip: Ship?, sourceShip: Ship? = null): Vector3d {
        val result = Vector3d(position)
        val ship = sourceShip ?: level?.getShipManagingPos(result)
        if (ship != targetShip) {
            if (ship != null && !alreadyInWorld(result.x, result.y, result.z)) ship.shipToWorld.transformPosition(result)
            if (targetShip != null && !alreadyInShipyard(result.x, result.y, result.z)) targetShip.worldToShip.transformPosition(result)
        }
        return result
    }

    /**
     * Transform [position] to shipspace of a set ship.
     *
     * If [targetShip] is null, position is transformed to worldspace.
     */
    @JvmOverloads
    fun toSameSpaceAs(level: Level?, position: Vec3, targetShip: Ship?, sourceShip: Ship? = null): Vec3 {
        return toSameSpaceAs(level, position.toJOML(), targetShip, sourceShip).toMinecraft()
    }

    /**
     * Transform [position] to the basis of [target].
     *
     * If [target] is managed by a ship, [position] is transformed to shipspace of that ship; otherwise, transform to
     * worldspace.
     */
    fun toSameSpaceAs(level: Level?, position: Vector3dc, target: Vector3dc): Vector3d {
        return toSameSpaceAs(level, position, level.getShipManagingPos(target))
    }

    /**
     * Transform [position] to the basis of [target].
     *
     * If [target] is managed by a ship, [position] is transformed to shipspace of that ship; otherwise, transform to
     * worldspace.
     */
    fun toSameSpaceAs(level: Level?, position: Vec3, target: Vec3): Vec3 {
        return toSameSpaceAs(level, position.toJOML(), level.getShipManagingPos(target))
            .toMinecraft()
    }

    /**
     * Transform [position] to the basis of [target].
     *
     * If [target] is managed by a ship, [position] is transformed to shipspace of that ship; otherwise, transform to
     * worldspace.
     */
    fun toSameSpaceAs(level: Level?, position: Vec3, target: BlockPos): Vec3 {
        return toSameSpaceAs(level, position.toJOML(), level.getShipManagingPos(target))
            .toMinecraft()
    }

    /**
     * Transform a position ([px], [py], [pz]) to the basis of [target].
     *
     * If [target] is managed by a ship, position is transformed to shipspace of that ship; otherwise, transform to
     * worldspace.
     */
    fun toSameSpaceAs(level: Level?, px: Double, py: Double, pz: Double, target: Vec3): Vec3 {
        return toSameSpaceAs(level, Vector3d(px, py, pz), target.toJOML())
            .toMinecraft()
    }

    /**
     * Transform a position ([px], [py], [pz]) to the basis of [target].
     *
     * If [target] is managed by a ship, position is transformed to shipspace of that ship; otherwise, transform to
     * worldspace.
     */
    fun toSameSpaceAs(level: Level?, px: Double, py: Double, pz: Double, target: BlockPos): Vec3 {
        return toSameSpaceAs(level, Vector3d(px, py, pz), level.getShipManagingPos(target))
            .toMinecraft()
    }

    /**
     * Get the vanilla heightmap position in world space, then raycast only the space above it for ships.
     */
    fun getWorldHeightmapPosIncludingShips(level: Level, types: Types, pos: BlockPos): BlockPos {
        val worldHeight = BlockPos.containing(toSameSpaceAs(level, level.getHeightmapPos(types, pos).center, targetShip = null))
        val shipSurfaceHit = getShipHeightmapHitAboveWorldHeight(level, types, worldHeight) ?: return worldHeight
        val shipHeightY = Mth.floor(Math.nextDown(shipSurfaceHit.location.y)) + 1
        return BlockPos(worldHeight.x, shipHeightY, worldHeight.z)
    }

    fun getWorldHeightIncludingShips(level: Level, types: Types, x: Int, z: Int): Int =
        getWorldHeightmapPosIncludingShips(level, types, BlockPos(x, level.minBuildHeight, z)).y

    fun getShipHeightmapPosAboveWorldHeight(level: Level, types: Types, worldHeight: BlockPos): BlockPos? {
        return getShipHeightmapHitAboveWorldHeight(level, types, worldHeight)?.blockPos?.immutable()
    }

    fun getShipHeightmapHitAboveWorldHeight(level: Level, types: Types, worldHeight: BlockPos): BlockHitResult? =
        getShipHeightmapHitAboveWorldHeight(level, types, worldHeight.center)

    fun getShipHeightmapHitAboveWorldHeight(level: Level, types: Types, end: Vec3): BlockHitResult? {
        val top = ShipShadows.skyTraceTop(level)
        if (end.y >= top) return null
        val start = Vec3(end.x, top, end.z)
        if (types == Types.MOTION_BLOCKING_NO_LEAVES) {
            return clipAboveWorldHeightIgnoringLeafHits(level, start, end)
        }

        val blockClip = when (types) {
            Types.WORLD_SURFACE, Types.WORLD_SURFACE_WG -> ClipContext.Block.OUTLINE
            else -> ClipContext.Block.COLLIDER
        }
        val fluidClip = when (types) {
            Types.MOTION_BLOCKING, Types.MOTION_BLOCKING_NO_LEAVES, Types.WORLD_SURFACE, Types.WORLD_SURFACE_WG ->
                ClipContext.Fluid.ANY
            else -> ClipContext.Fluid.NONE
        }
        val hit = level.clipIncludeShips(
            ClipContext(start, end, blockClip, fluidClip, null as Entity?),
            skipWorld = true
        )
        return if (hit.type == HitResult.Type.MISS) null else hit
    }

    // ClipContext cannot express MOTION_BLOCKING_NO_LEAVES exactly, so this retries through leaf hits
    private fun clipAboveWorldHeightIgnoringLeafHits(
        level: Level,
        start: Vec3,
        end: Vec3
    ): BlockHitResult? {
        var currentStart = start

        while (true) {
            val hit = level.clipIncludeShips(
                ClipContext(currentStart, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, null as Entity?),
                skipWorld = true
            )

            if (hit.type == HitResult.Type.MISS) {
                return null
            }

            val hitPos = hit.blockPos
            if (!level.getBlockState(hitPos).`is`(BlockTags.LEAVES)) {
                return hit
            }

            currentStart = hit.location.add(0.0, -0.25, 0.0)

            if (currentStart.y <= end.y) {
                return null
            }
        }
    }

    /**
     * For [pos] on a ship, combine on-ship light value with light at world space location of that block.
     * Not a replacement for ray casting occlusion check since no other ships are accounted for.
     *
     * Block lighting is added (4 in shipyard + 7 in world = result of 11) while sky lighting is occluded (15 in shipyard + 0 in world = result of 0)
     *
     * If [pos] is not managed by a ship, returns vanilla brightness value at that position.
     */
    @JvmOverloads
    fun getCompoundBrightness(level: Level, lightType: LightLayer, pos: BlockPos, ship: Ship? = null): Int {
        val ship = ship ?: level.getShipManagingPos(pos)
        val listener = level.lightEngine.getLayerListener(lightType)
        if (ship == null) return listener.getLightValue(pos)

        val worldPos = BlockPos.containing(ship.shipToWorld.transformPosition(pos.center))
        return when (lightType) {
            LightLayer.BLOCK -> {
                // Block lighting: combine on-ship light with in-world.
                (listener.getLightValue(pos) + listener.getLightValue(worldPos))
                    .coerceAtMost(15)
            }
            LightLayer.SKY -> {
                // Sky lighting: lower lighting indicates sky occlusion. Choose that one.
                minOf(
                    listener.getLightValue(pos),
                    listener.getLightValue(worldPos)
                )
            }
        }
    }


}
