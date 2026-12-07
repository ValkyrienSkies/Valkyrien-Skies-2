package org.valkyrienskies.mod.mixin.accessors.server.level;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkMap.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    @Invoker("updateChunkTracking")
    void callUpdateChunkTracking(ServerPlayer player, ChunkPos pos,
        MutableObject<ClientboundLevelChunkWithLightPacket> packets,
        boolean withinMaxWatchDistance, boolean withinViewDistance);

    @Invoker("playerLoadedChunk")
    void callPlayerLoadedChunk(ServerPlayer player,
        MutableObject<ClientboundLevelChunkWithLightPacket> packets,
        net.minecraft.world.level.chunk.LevelChunk chunk);

    @Invoker("getChunks")
    Iterable<ChunkHolder> callGetChunks();

    @Invoker("anyPlayerCloseEnoughForSpawning")
    boolean callAnyPlayerCloseEnoughForSpawning(ChunkPos chunkPos);

    @Invoker("getVisibleChunkIfPresent")
    ChunkHolder callGetVisibleChunkIfPresent(long l);

    @Invoker("getUpdatingChunkIfPresent")
    ChunkHolder callGetUpdatingChunkIfPresent(long l);

    @Invoker("save")
    boolean callSave(ChunkAccess chunkAccess);

    @Accessor("toDrop")
    LongSet getToDrop();

    @Invoker("processUnloads")
    void callProcessUnloads(BooleanSupplier booleanSupplier);

    @Accessor("poiManager")
    PoiManager getPoiManager();

    @Invoker("markPosition")
    byte callMarkPosition(ChunkPos chunkPos, ChunkStatus.ChunkType chunkType);

    @Accessor("distanceManager")
    DistanceManager getDistanceManager();

    @Invoker("getChunkQueueLevel")
    java.util.function.IntSupplier callGetChunkQueueLevel(long chunkPosLong);

    @Accessor("entityMap")
    Int2ObjectMap<ChunkMap.TrackedEntity> getEntityMap();

    @Invoker("readChunk")
    CompletableFuture<Optional<CompoundTag>> callReadChunk(ChunkPos chunkPos);
}
