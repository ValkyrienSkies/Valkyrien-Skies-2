package org.valkyrienskies.mod.client

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import java.lang.ref.WeakReference
import java.util.concurrent.CompletableFuture
import java.util.function.LongPredicate
import net.minecraft.Util
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.Mth
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.PalettedContainer
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.shipObjectWorld
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * How much a ship's blocks shelter a carried particle from the wind of the ship's motion, from 0 (open air) to 1.
 * A particle is sheltered by the nearest motion-blocking block upwind and fully when it
 * sits against a block's windward face. Each ship keeps a mask of its motion-blocking blocks, one bit per cell,
 * rebuilt when its blocks or bounds change.
 */
object ShipParticleShelter {

    private val FULL = LongArray(64) { -1L }

    private class ShelterMask(
        val sectionX: Int, val sectionY: Int, val sectionZ: Int,
        val width: Int, val height: Int, val depth: Int,
        val bricks: Array<LongArray?>
    ) {
        fun blocks(x: Int, y: Int, z: Int): Boolean {
            val sx = (x shr 4) - sectionX
            val sy = (y shr 4) - sectionY
            val sz = (z shr 4) - sectionZ
            if (sx < 0 || sy < 0 || sz < 0 || sx >= width || sy >= height || sz >= depth) return false
            val brick = bricks[(sx * height + sy) * depth + sz] ?: return false
            return isSet(brick, cellIndex(x and 15, y and 15, z and 15))
        }
    }

    private fun cellIndex(x: Int, y: Int, z: Int): Int = y shl 8 or (z shl 4) or x

    private fun isSet(brick: LongArray, i: Int): Boolean = brick[i shr 6] ushr (i and 63) and 1L != 0L

    private fun set(brick: LongArray, i: Int) {
        brick[i shr 6] = brick[i shr 6] or (1L shl (i and 63))
    }

    private class Entry {
        var mask: ShelterMask? = null
        var box: AABBic? = null
        var building: CompletableFuture<ShelterMask?>? = null
        var dirty = true
    }

    private val ships = Long2ObjectOpenHashMap<Entry>()
    private var shipsLevel = WeakReference<ClientLevel>(null)

    // Reused for each particle's wind direction, so the per-particle call does not allocate
    private val windDirection = Vector3d()

    @JvmStatic
    fun invalidate(shipId: Long) {
        ships.get(shipId)?.dirty = true
    }

    @JvmStatic
    fun prune(level: ClientLevel) {
        if (shipsLevel.get() !== level) {
            ships.clear()
            shipsLevel = WeakReference(level)
            return
        }
        val loadedShips = level.shipObjectWorld.loadedShips
        ships.keys.removeIf(LongPredicate { loadedShips.getById(it) == null })
    }

    @JvmStatic
    fun at(level: ClientLevel, ship: ClientShip, toShip: Matrix4dc, local: Vector3dc, velocity: Vector3dc): Float {
        val reach = VSGameConfig.CLIENT.Performance.particleShelterReach
        if (reach == 0) return 0f
        val mask = mask(level, ship) ?: return 0f
        val along = toShip.transformDirection(windDirection.set(velocity)).normalize()
        if (march(mask, local, -along.x, -along.y, -along.z, 1, Double.MAX_VALUE) >= 0) return 1f
        val entry = march(mask, local, along.x, along.y, along.z, Int.MAX_VALUE, reach.toDouble())
        // Measured to the blocking cell's centre
        return if (entry < 0) 0f else min(1.0, exp((0.5 - entry) / reach.toDouble())).toFloat()
    }

    private fun march(mask: ShelterMask, p: Vector3dc, ux: Double, uy: Double, uz: Double, cells: Int, limit: Double): Double {
        var x = Mth.floor(p.x())
        var y = Mth.floor(p.y())
        var z = Mth.floor(p.z())
        val stepX = if (ux > 0) 1 else -1
        val stepY = if (uy > 0) 1 else -1
        val stepZ = if (uz > 0) 1 else -1
        val deltaX = abs(1 / ux)
        val deltaY = abs(1 / uy)
        val deltaZ = abs(1 / uz)
        var nextX = firstCrossing(p.x(), x, ux, deltaX)
        var nextY = firstCrossing(p.y(), y, uy, deltaY)
        var nextZ = firstCrossing(p.z(), z, uz, deltaZ)
        for (crossed in 0 until cells) {
            val t: Double
            if (nextX <= nextY && nextX <= nextZ) {
                t = nextX
                x += stepX
                nextX += deltaX
            } else if (nextY <= nextZ) {
                t = nextY
                y += stepY
                nextY += deltaY
            } else {
                t = nextZ
                z += stepZ
                nextZ += deltaZ
            }
            if (!(t <= limit)) return -1.0
            if (mask.blocks(x, y, z)) return t
        }
        return -1.0
    }

    private fun firstCrossing(p: Double, cell: Int, u: Double, delta: Double): Double = when {
        u > 0 -> (cell + 1 - p) * delta
        u < 0 -> (p - cell) * delta
        else -> Double.POSITIVE_INFINITY
    }

    private fun mask(level: ClientLevel, ship: ClientShip): ShelterMask? {
        val entry = ships.computeIfAbsent(ship.id) { Entry() }
        entry.building?.takeIf { it.isDone }?.let {
            entry.mask = it.join()
            entry.building = null
        }
        val box = ship.shipAABB
        if (box != entry.box) entry.dirty = true
        if (entry.dirty && entry.building == null) {
            entry.dirty = false
            entry.box = box
            entry.building = build(level, box)
        }
        return entry.mask
    }

    private fun build(level: ClientLevel, box: AABBic?): CompletableFuture<ShelterMask?> {
        if (box == null) return CompletableFuture.completedFuture(null)
        val sectionX = box.minX() shr 4
        val sectionY = box.minY() shr 4
        val sectionZ = box.minZ() shr 4
        val width = ((box.maxX() - 1) shr 4) - sectionX + 1
        val height = ((box.maxY() - 1) shr 4) - sectionY + 1
        val depth = ((box.maxZ() - 1) shr 4) - sectionZ + 1
        val states = arrayOfNulls<PalettedContainer<BlockState>>(width * height * depth)
        val bricks = arrayOfNulls<LongArray>(states.size)
        for (sx in 0 until width) {
            for (sz in 0 until depth) {
                val chunk = level.chunkSource.getChunk(sectionX + sx, sectionZ + sz, false) ?: continue
                for (sy in 0 until height) {
                    val section = chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY + sy))
                    val index = (sx * height + sy) * depth + sz
                    if (section.hasOnlyAir() || !section.maybeHas(BlockState::blocksMotion)) continue
                    if (section.maybeHas { !it.blocksMotion() }) {
                        states[index] = section.states.copy()
                    } else {
                        bricks[index] = FULL
                    }
                }
            }
        }
        return CompletableFuture.supplyAsync({
            for (s in states.indices) {
                val section = states[s] ?: continue
                val brick = LongArray(64)
                for (i in 0 until 4096) {
                    if (section.get(i and 15, i shr 8, (i shr 4) and 15).blocksMotion()) set(brick, i)
                }
                bricks[s] = brick
            }
            ShelterMask(sectionX, sectionY, sectionZ, width, height, depth, bricks)
        }, Util.backgroundExecutor())
    }
}
