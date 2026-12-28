package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.phys.Vec3
import org.joml.Vector3d
import org.joml.primitives.AABBd
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import java.util.WeakHashMap

object ShipShadows {
    private class Cache {
        var tick = Long.MIN_VALUE
        var shipCount = -1
        var top = 0.0
        val values = HashMap<BlockPos, Int>()
    }

    private val caches = WeakHashMap<Level, Cache>()

    @JvmStatic
    @Synchronized
    fun clear() = caches.clear()

    @Synchronized
    private fun cacheFor(level: Level): Cache {
        val cache = caches.getOrPut(level) { Cache() }
        val ships = level.shipObjectWorld.loadedShips
        if (cache.tick != level.gameTime || cache.shipCount != ships.size) {
            cache.values.clear()
            cache.tick = level.gameTime
            cache.shipCount = ships.size
            cache.top = level.maxBuildHeight.toDouble()
            for (ship in ships) if (ship.chunkClaimDimension == level.dimensionId) {
                cache.top = maxOf(cache.top, ship.worldAABB.maxY() + 1.0)
            }
        }
        return cache
    }

    fun skyTraceTop(level: Level) = cacheFor(level).top

    fun traceOpaque(getter: BlockGetter, start: Vec3, end: Vec3, loaded: (BlockPos) -> Boolean): Boolean {
        return BlockGetter.traverseBlocks(start, end, getter, { world, cell ->
            if (!loaded(cell)) null else {
                val state = world.getBlockState(cell)
                if (!state.isAir && (state.canOcclude() || state.getLightBlock(world, cell) >= 15) &&
                    state.getShape(world, cell).clip(start, end, cell) != null) true else null
            }
        }, { false }) ?: false
    }

    fun skyBrightness(level: ServerLevel, pos: BlockPos, original: Int): Int {
        if (!VSGameConfig.SERVER.ShipInteractions.shipShadows || original <= 0 ||
            !level.dimensionType().hasSkyLight()) return original
        val cache = cacheFor(level)
        if (cache.values.size > 16384) cache.values.clear()
        return cache.values.getOrPut(pos.immutable()) { calculate(level, pos, cache.top) }.coerceAtMost(original)
    }

    private fun calculate(level: ServerLevel, pos: BlockPos, top: Double): Int {
        val owner = level.getShipManagingPos(pos)
        val world = Vector3d(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
        owner?.shipToWorld?.transformPosition(world)
        val worldPos = BlockPos.containing(world.x, world.y, world.z)
        var sky = level.lightEngine.getLayerListener(LightLayer.SKY).getLightValue(worldPos)
        val ships = level.shipObjectWorld.loadedShips
        if (world.y >= top || sky <= 0) return sky
        val column = AABBd(world.x - 0.001, world.y + 0.01, world.z - 0.001,
            world.x + 0.001, top, world.z + 0.001)
        for (ship in ships.getIntersecting(column, level.dimensionId)) {
            // The ship's own light engine already includes its roof.
            if (ship.id == owner?.id) continue
            val bounds = ship.worldAABB
            val bottom = maxOf(world.y + 0.01, bounds.minY() - 0.01)
            val upper = minOf(top, bounds.maxY() + 0.01)
            if (bottom >= upper) continue
            val start = ship.worldToShip.transformPosition(Vector3d(world.x, bottom, world.z)).toMinecraft()
            val end = ship.worldToShip.transformPosition(Vector3d(world.x, upper, world.z)).toMinecraft()
            val blocked = traceOpaque(level, start, end) { cell ->
                ship.activeChunksSet.contains(cell.x shr 4, cell.z shr 4) && level.hasChunkAt(cell)
            }
            if (blocked) sky = 0
            if (sky == 0) break
        }
        return sky
    }
}
