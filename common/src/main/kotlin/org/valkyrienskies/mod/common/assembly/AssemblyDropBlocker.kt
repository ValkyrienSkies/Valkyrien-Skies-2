package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level

/**
 * Stops drops at the given blocks while assembly removes them. Without this, removing one block can break another selected block
 * that the ship already has a copy of, such as a piston head breaking its piston, which would duplicate drops.
 */
object AssemblyDropBlocker {
    private var level: Level? = null
    private var blocks: Set<BlockPos> = emptySet()

    fun withoutDropsAt(level: Level, blocks: Set<BlockPos>, action: () -> Unit) {
        val outerLevel = this.level
        val outerBlocks = this.blocks
        this.level = level
        this.blocks = blocks
        try {
            action()
        } finally {
            this.level = outerLevel
            this.blocks = outerBlocks
        }
    }

    @JvmStatic
    fun isDropBlockedAt(level: Level, pos: BlockPos): Boolean = this.level === level && pos in blocks
}
