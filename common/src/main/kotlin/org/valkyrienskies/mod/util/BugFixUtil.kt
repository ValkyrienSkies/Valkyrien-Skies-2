package org.valkyrienskies.mod.util

import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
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

    fun isCollisionBoxTooBig(aabb: AABB): Boolean {
        // This previously used to check aabb.xsize > 1000 && aabb.ysize > 1000 && aabb.zsize > 1000
        // However, that breaks because beacons on large worlds query a 1x1 collision box up to world height
        // We'll check using the area instead.
        return aabb.xsize * aabb.ysize * aabb.zsize > 100_000_000
    }
}
