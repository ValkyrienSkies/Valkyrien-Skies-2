package org.valkyrienskies.mod.compat.create

import com.simibubi.create.content.kinetics.steamEngine.PoweredShaftBlock
import com.simibubi.create.content.kinetics.steamEngine.SteamEngineBlock
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.util.GameTickOnly

@OptIn(GameTickOnly::class)
internal fun steamEngineConnections(
    level: ServerLevel, ship: LoadedServerShip, blocks: Set<BlockPos>
): Map<BlockPos, List<BlockPos>> {
    val links = HashMap<BlockPos, MutableList<BlockPos>>()
    ship.activeChunksSet.forEach { x, z ->
        val chunk = level.chunkSource.getChunkNow(x, z) ?: return@forEach
        for (engine in chunk.blockEntitiesPos) {
            val state = chunk.getBlockState(engine)
            if (state.block !is SteamEngineBlock) continue
            val shaft = SteamEngineBlock.getShaftPos(state, engine)
            if (shaft !in blocks) continue
            val shaftState = level.getBlockState(shaft)
            if (shaftState.block !is PoweredShaftBlock || !SteamEngineBlock.isShaftValid(state, shaftState)) continue
            links.getOrPut(engine) { ArrayList() }.add(shaft)
            links.getOrPut(shaft) { ArrayList() }.add(engine)
        }
    }
    return links
}
