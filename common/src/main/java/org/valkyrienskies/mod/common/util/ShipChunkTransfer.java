package org.valkyrienskies.mod.common.util;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.ticks.SerializableTickContainer;

public final class ShipChunkTransfer {
    private ShipChunkTransfer() {}

    public static void validate(final LevelChunk chunk, final LevelHeightAccessor destination) {
        if (destination.getMinBuildHeight() <= chunk.getMinBuildHeight()
            && destination.getMaxBuildHeight() >= chunk.getMaxBuildHeight()) return;

        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            final int y = chunk.getSectionYFromSectionIndex(i) << 4;
            if (!destination.isOutsideBuildHeight(y)) continue;
            final var pending = chunk.getPostProcessing()[i];
            if (!chunk.getSection(i).hasOnlyAir() || (pending != null && !pending.isEmpty())) {
                throw outsideHeight(destination, y);
            }
        }
        for (final BlockPos pos : chunk.getBlockEntitiesPos()) {
            if (destination.isOutsideBuildHeight(pos)) throw outsideHeight(destination, pos.getY());
        }
        final var ticks = chunk.getTicksForSerialization();
        validateTicks(ticks.blocks(), destination);
        validateTicks(ticks.fluids(), destination);
    }

    static void validateTicks(final SerializableTickContainer<?> ticks, final LevelHeightAccessor destination) {
        final ListTag saved = (ListTag) ticks.save(0L, ignored -> "");
        for (int i = 0; i < saved.size(); i++) {
            final int y = saved.getCompound(i).getInt("y");
            if (destination.isOutsideBuildHeight(y)) throw outsideHeight(destination, y);
        }
    }

    private static IllegalArgumentException outsideHeight(final LevelHeightAccessor destination, final int y) {
        return new IllegalArgumentException("Shipyard data at Y=" + y + " is outside the destination build range "
            + destination.getMinBuildHeight() + " to " + (destination.getMaxBuildHeight() - 1));
    }

    public static ProtoChunk copyAsProtoChunk(final LevelChunk source, final ServerLevel destination) {
        final CompoundTag data = ChunkSerializer.write((ServerLevel) source.getLevel(), source);
        alignPostProcessing(data, source, destination);
        data.putString("Status", ChunkStatus.EMPTY.toString());
        final ProtoChunk copy = ChunkSerializer.read(destination, destination.getPoiManager(), source.getPos(), data);
        if (!copy.getBlockEntitiesPos().containsAll(source.getBlockEntitiesPos())) {
            throw new IllegalStateException("Incomplete block entity transfer for chunk " + source.getPos());
        }
        return copy;
    }

    static void alignPostProcessing(final CompoundTag chunk, final LevelHeightAccessor source,
                                    final LevelHeightAccessor destination) {
        if (source.getMinSection() == destination.getMinSection() && source.getMaxSection() == destination.getMaxSection()) return;
        final ListTag entries = chunk.getList("PostProcessing", Tag.TAG_LIST);
        final ListTag aligned = new ListTag();
        for (int y = destination.getMinSection(); y < destination.getMaxSection(); y++) {
            final int index = source.getSectionIndexFromSectionY(y);
            aligned.add(index >= 0 && index < entries.size() ? entries.getList(index) : new ListTag());
        }
        chunk.put("PostProcessing", aligned);
    }
}
