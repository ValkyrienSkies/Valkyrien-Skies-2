package org.valkyrienskies.mod.util

import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBic
import org.valkyrienskies.mod.api.toMinecraft
import java.util.function.LongPredicate

object BugFixUtil {
    @JvmStatic
    fun processChunkUnloads(pending: LongSet, unload: LongPredicate) {
        if (pending.isEmpty()) return
        for (key in pending.toLongArray()) {
            if (!pending.remove(key)) continue
            var complete = false
            try {
                complete = unload.test(key)
            } finally {
                if (!complete) pending.add(key)
            }
        }
    }

    internal fun sweepQueryBounds(area: AABB): AABB? {
        if (!area.size.isFinite() || isCollisionBoxTooBig(area)) return null
        val limit = Level.MAX_LEVEL_SIZE.toDouble()
        if (area.minX >= limit || area.maxX <= -limit || area.minZ >= limit || area.maxZ <= -limit) return null
        if (area.minX >= -limit && area.maxX <= limit && area.minZ >= -limit && area.maxZ <= limit) return area
        return AABB(
            maxOf(-limit, area.minX), area.minY, maxOf(-limit, area.minZ),
            minOf(limit, area.maxX), area.maxY, minOf(limit, area.maxZ)
        )
    }

    @JvmStatic
    fun shipCollisionBounds(area: AABBdc, hull: AABBic?): AABB? = shipCollisionBounds(area.toMinecraft(), hull)

    internal fun shipCollisionBounds(area: AABB, hull: AABBic?): AABB? {
        if (!area.size.isFinite()) return null
        if (hull == null) return area.takeUnless(::isCollisionBoxTooBig)
        val x0 = maxOf(area.minX, hull.minX() - 1.0)
        val y0 = maxOf(area.minY, hull.minY() - 1.0)
        val z0 = maxOf(area.minZ, hull.minZ() - 1.0)
        val x1 = minOf(area.maxX, hull.maxX() + 1.0)
        val y1 = minOf(area.maxY, hull.maxY() + 1.0)
        val z1 = minOf(area.maxZ, hull.maxZ() + 1.0)
        if (x0 > x1 || y0 > y1 || z0 > z1) return null
        val clipped = if (x0 == area.minX && y0 == area.minY && z0 == area.minZ &&
            x1 == area.maxX && y1 == area.maxY && z1 == area.maxZ) area else AABB(x0, y0, z0, x1, y1, z1)
        if (isCollisionBoxTooBig(area) && clipped.xsize * clipped.ysize * clipped.zsize > 1_000_000) return null
        return clipped.takeUnless(::isCollisionBoxTooBig)
    }

    fun isCollisionBoxTooBig(aabb: AABB): Boolean {
        // This previously used to check aabb.xsize > 1000 && aabb.ysize > 1000 && aabb.zsize > 1000
        // However, that breaks because beacons on large worlds query a 1x1 collision box up to world height
        // We'll check using the area instead.
        return aabb.xsize * aabb.ysize * aabb.zsize > 100_000_000
    }
}
