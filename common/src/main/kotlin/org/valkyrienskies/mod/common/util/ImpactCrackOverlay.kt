package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import org.valkyrienskies.core.api.events.BlockCrackEvent
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.toWorldCoordinates
import java.util.WeakHashMap

internal object ImpactCrackOverlay {
    private data class Mark(val owner: Long, val id: Int, val stage: Int)
    private val levels = WeakHashMap<ServerLevel, Map<BlockPos, Mark>>()
    private var nextId = -1

    fun update(level: ServerLevel, event: BlockCrackEvent) {
        val previous = levels[level].orEmpty()
        val ground = level.shipObjectWorld.dimensionToGroundBodyIdImmutable[level.dimensionId]
        val next = HashMap<BlockPos, Mark>()
        for (cell in event.cells) {
            val pos = BlockPos(cell.x, cell.y, cell.z)
            if (cell.owner == ground) {
                if (level.isBlockInShipyard(pos)) continue
            } else if (level.getShipManagingPos(pos)?.id != cell.owner) continue
            val old = previous[pos]?.takeIf { it.owner == cell.owner }
            next[pos] = Mark(cell.owner, old?.id ?: nextId--, cell.stage)
        }
        for ((pos, mark) in previous) {
            if (next[pos]?.id != mark.id) clear(level, pos, mark.id)
        }
        for ((pos, mark) in next) {
            if (previous[pos] != mark) send(level, pos, mark)
        }
        if (next.isEmpty()) levels.remove(level) else levels[level] = next
    }

    fun tick(level: ServerLevel, enabled: Boolean) {
        val marks = levels[level] ?: return
        if (!enabled) {
            for ((pos, mark) in marks) clear(level, pos, mark.id)
            levels.remove(level)
        } else if (level.gameTime % 80L == 0L) {
            for ((pos, mark) in marks) send(level, pos, mark)
        }
    }

    private fun clear(level: ServerLevel, pos: BlockPos, id: Int) {
        val packet = ClientboundBlockDestructionPacket(id, pos, -1)
        for (player in level.players()) player.connection.send(packet)
    }

    private fun send(level: ServerLevel, pos: BlockPos, mark: Mark) {
        val center = level.toWorldCoordinates(Vec3.atCenterOf(pos))
        val packet = ClientboundBlockDestructionPacket(mark.id, pos, mark.stage)
        for (player in level.players()) {
            if (player.distanceToSqr(center) <= 32.0 * 32.0) player.connection.send(packet)
        }
    }
}
