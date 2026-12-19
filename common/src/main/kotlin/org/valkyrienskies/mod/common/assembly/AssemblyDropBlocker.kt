package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import java.util.concurrent.ConcurrentHashMap

/**
 * Stops drops at the given blocks while assembly removes them. Without this, removing one block can break another selected block
 * that the ship already has a copy of, such as a piston head breaking its piston, which would duplicate drops.
 */
object AssemblyDropBlocker {
    private val blocked = ConcurrentHashMap<Level, Set<BlockPos>>()

    fun withoutDropsAt(level: Level, blocks: Set<BlockPos>, action: () -> Unit) {
        val outer = blocked.put(level, blocks)
        try {
            action()
        } finally {
            if (outer == null) blocked.remove(level) else blocked[level] = outer
        }
    }

    @JvmStatic
    fun isDropBlockedAt(level: Level, pos: BlockPos): Boolean = blocked[level]?.contains(pos) == true
}
