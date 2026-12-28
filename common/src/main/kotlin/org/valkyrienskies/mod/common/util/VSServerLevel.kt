package org.valkyrienskies.mod.common.util

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.world.level.chunk.ProtoChunk

// Used on Level to get a Level to remove a chunk from its tracking
interface VSServerLevel {
    fun queueTerrainRefresh(min: BlockPos, max: BlockPos)
    fun removeChunk(chunkX: Int, chunkZ: Int)
    fun addPendingForcedChunk(chunkX: Int, chunkZ: Int)

    /**
     * Returns the set of pending forced chunk positions (as packed longs).
     * Used during startup to synchronously pre-load ship chunks.
     */
    fun getPendingForcedChunks(): LongOpenHashSet
}

// Used on LevelChunk to delete all blocks and block entities in a LevelChunk
interface VSLevelChunk {
    fun clearChunk()

    fun copyChunkFromOtherDimension(protoChunk: ProtoChunk)
}
