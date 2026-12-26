package org.valkyrienskies.mod.common.world

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData.BlockEntityTagOutput
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.UpgradeData
import net.minecraft.world.ticks.LevelChunkTicks
import java.util.function.Consumer

/** Placeholder chunks for when the client has not received ship chunk data from the server. */
class EmptyShipChunk(level: Level, pos: ChunkPos, private val airSections: Array<LevelChunkSection>) :
    LevelChunk(level, pos, UpgradeData.EMPTY, LevelChunkTicks(), LevelChunkTicks(), 0L, airSections, null, null) {

    override fun setBlockState(pos: BlockPos, state: BlockState, isMoving: Boolean): BlockState? {
        if (!state.isAir) ownSection(getSectionIndex(pos.y))
        return super.setBlockState(pos, state, isMoving)
    }

    override fun replaceWithPacketData(
        buf: FriendlyByteBuf,
        tag: CompoundTag,
        consumer: Consumer<BlockEntityTagOutput>
    ) {
        sections.indices.forEach(::ownSection)
        super.replaceWithPacketData(buf, tag, consumer)
    }

    private fun ownSection(index: Int) {
        if (sections[index] === airSections[index]) {
            sections[index] = LevelChunkSection(level.registryAccess().registryOrThrow(Registries.BIOME))
        }
    }
}
