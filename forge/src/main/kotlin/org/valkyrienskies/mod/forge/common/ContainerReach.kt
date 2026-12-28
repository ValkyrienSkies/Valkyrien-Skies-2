package org.valkyrienskies.mod.forge.common

import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.entity.BlockEntity
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.valkyrienskies.mod.common.squaredDistanceToPhysicalBlock

internal object ContainerReach {
    @JvmStatic
    fun stillValid(block: BlockEntity, player: Player, reach: Double): Boolean {
        val level = block.level ?: return false
        val pos = block.blockPos
        if (level.getBlockEntity(pos) !== block) return false
        val distance = if (level.isBlockInShipyard(pos)) {
            level.squaredDistanceToPhysicalBlock(pos, player.position())
        } else {
            player.distanceToSqr(pos.x + .5, pos.y + .5, pos.z + .5)
        }
        return distance <= reach * reach
    }
}
