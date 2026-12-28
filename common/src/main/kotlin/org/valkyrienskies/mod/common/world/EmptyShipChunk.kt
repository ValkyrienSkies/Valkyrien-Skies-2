package org.valkyrienskies.mod.common.world

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.chunk.UpgradeData
import net.minecraft.world.ticks.LevelChunkTicks
import org.valkyrienskies.mod.mixin.accessors.world.level.chunk.LevelChunkSectionAccessor

/** Placeholder chunks for when the client has not received ship chunk data from the server. */
class EmptyShipChunk(level: Level, pos: ChunkPos, airSection: LevelChunkSection) :
    LevelChunk(level, pos, UpgradeData.EMPTY, LevelChunkTicks(), LevelChunkTicks(), 0L,
        Array(level.sectionsCount) { EmptyShipSection(airSection) }, null, null)

// All placeholders share the air section's blocks to save memory, so a section gets its own before they can change.
private class EmptyShipSection(airSection: LevelChunkSection) :
    LevelChunkSection(airSection.states, airSection.biomes) {

    private var sharesBlocks = true

    override fun getStates(): PalettedContainer<BlockState> {
        ownBlocks()
        return super.getStates()
    }

    override fun setBlockState(x: Int, y: Int, z: Int, state: BlockState, useLocks: Boolean): BlockState {
        ownBlocks()
        return super.setBlockState(x, y, z, state, useLocks)
    }

    override fun acquire() {
        ownBlocks()
        super.acquire()
    }

    override fun read(buf: FriendlyByteBuf) {
        ownBlocks()
        super.read(buf)
    }

    @Synchronized
    private fun ownBlocks() {
        if (!sharesBlocks) return
        // Writing to a copy() of the shared blocks would resize the shared ones
        (this as LevelChunkSectionAccessor).`vs$setStates`(super.getStates().recreate())
        sharesBlocks = false
    }
}
