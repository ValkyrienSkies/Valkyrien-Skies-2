package org.valkyrienskies.mod.common.util;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
import org.valkyrienskies.core.internal.VsiTerrainTransferException;

public final class ShipChunkTransfer {
    private ShipChunkTransfer() {}

    private static final class Occupied {
        private int min = Integer.MAX_VALUE;
        private int max = Integer.MIN_VALUE;

        void add(final int y) {
            min = Math.min(min, y);
            max = Math.max(max, y);
        }

        void addTicks(final SerializableTickContainer<?> ticks) {
            final ListTag saved = (ListTag) ticks.save(0L, ignored -> "");
            for (int i = 0; i < saved.size(); i++) add(saved.getCompound(i).getInt("y"));
        }

        void addChunk(final LevelChunk chunk) {
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                final var pending = chunk.getPostProcessing()[i];
                if (!chunk.getSection(i).hasOnlyAir() || (pending != null && !pending.isEmpty())) {
                    final int y = chunk.getSectionYFromSectionIndex(i) << 4;
                    add(y);
                    add(y + 15);
                }
            }
            for (final BlockPos pos : chunk.getBlockEntitiesPos()) add(pos.getY());
            final var ticks = chunk.getTicksForSerialization();
            addTicks(ticks.blocks());
            addTicks(ticks.fluids());
        }

        int offset(final LevelHeightAccessor destination) {
            if (min > max || (min >= destination.getMinBuildHeight() && max < destination.getMaxBuildHeight())) return 0;
            final int sections = (max >> 4) - (min >> 4) + 1;
            final int space = destination.getSectionsCount() - sections;
            if (space < 0) {
                throw new VsiTerrainTransferException("Shipyard data at Y=" + min + " to " + max
                    + " cannot fit in the destination build range " + destination.getMinBuildHeight()
                    + " to " + (destination.getMaxBuildHeight() - 1));
            }
            return (destination.getMinSection() + space / 2 - (min >> 4)) << 4;
        }
    }

    public static int offsetY(final Iterable<LevelChunk> chunks, final LevelHeightAccessor destination) {
        final Occupied occupied = new Occupied();
        for (final LevelChunk chunk : chunks) occupied.addChunk(chunk);
        return occupied.offset(destination);
    }

    public static ProtoChunk copyAsProtoChunk(final LevelChunk source, final ServerLevel destination, final int offsetY) {
        final Set<BlockPos> expected = new HashSet<>();
        for (final BlockPos pos : source.getBlockEntitiesPos()) expected.add(pos.offset(0, offsetY, 0));
        final CompoundTag data = ChunkSerializer.write((ServerLevel) source.getLevel(), source);
        alignPostProcessing(data, source, destination, offsetY);
        if (offsetY != 0) {
            final ListTag sections = data.getList("sections", Tag.TAG_COMPOUND);
            for (int i = sections.size() - 1; i >= 0; i--) {
                final CompoundTag section = sections.getCompound(i);
                final int y = section.getByte("Y") + (offsetY >> 4);
                if (y < destination.getMinSection() || y >= destination.getMaxSection()) {
                    sections.remove(i);
                    continue;
                }
                section.putByte("Y", (byte) y);
                section.remove("BlockLight");
                section.remove("SkyLight");
            }
            data.putInt("yPos", destination.getMinSection());
            data.remove("Heightmaps");
            data.remove("isLightOn");
            for (final String key : List.of("block_entities", "block_ticks", "fluid_ticks")) {
                final ListTag entries = data.getList(key, Tag.TAG_COMPOUND);
                for (int i = 0; i < entries.size(); i++) {
                    final CompoundTag entry = entries.getCompound(i);
                    entry.putInt("y", entry.getInt("y") + offsetY);
                }
            }
        }
        data.putString("Status", ChunkStatus.EMPTY.toString());
        final ProtoChunk copy = ChunkSerializer.read(destination, destination.getPoiManager(), source.getPos(), data);
        if (!copy.getBlockEntitiesPos().containsAll(expected)) {
            throw new VsiTerrainTransferException("Incomplete block entity transfer for chunk " + source.getPos());
        }
        return copy;
    }

    static void alignPostProcessing(final CompoundTag chunk, final LevelHeightAccessor source,
                                    final LevelHeightAccessor destination, final int offsetY) {
        if (offsetY == 0 && source.getMinSection() == destination.getMinSection()
            && source.getMaxSection() == destination.getMaxSection()) return;
        final ListTag entries = chunk.getList("PostProcessing", Tag.TAG_LIST);
        final ListTag aligned = new ListTag();
        for (int y = destination.getMinSection(); y < destination.getMaxSection(); y++) {
            final int index = source.getSectionIndexFromSectionY(y - (offsetY >> 4));
            aligned.add(index >= 0 && index < entries.size() ? entries.getList(index) : new ListTag());
        }
        chunk.put("PostProcessing", aligned);
    }
}
