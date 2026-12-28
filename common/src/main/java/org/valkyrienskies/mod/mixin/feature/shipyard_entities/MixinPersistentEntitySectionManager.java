package org.valkyrienskies.mod.mixin.feature.shipyard_entities;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.mixinducks.world.OfLevel;
import org.valkyrienskies.mod.util.BugFixUtil;

@Mixin(PersistentEntitySectionManager.class)
public abstract class MixinPersistentEntitySectionManager implements OfLevel {
    @Shadow
    @Final
    static Logger LOGGER;

    @Shadow
    @Final
    EntitySectionStorage<Entity> sectionStorage;

    @Unique
    private Level level;

    @Override
    public Level getLevel() {
        return level;
    }

    @Override
    public void setLevel(final Level level) {
        this.level = level;
        ((OfLevel) this.sectionStorage).setLevel(level);
    }

    @Shadow
    @Final
    private LongSet chunksToUnload;

    @Shadow
    @Final
    private Long2ObjectMap<Visibility> chunkVisibility;

    @Shadow
    public abstract void updateChunkStatus(ChunkPos pos, Visibility visibility);

    @Shadow
    private boolean processChunkUnload(final long l) {
        throw new IllegalStateException("This should not be invoked");
    }

    @Inject(
        method = "processUnloads", at = @At(value = "HEAD"), cancellable = true
    )
    private void replaceProcessUnloads(final CallbackInfo ci) {
        try {
            BugFixUtil.processChunkUnloads(chunksToUnload,
                key -> chunkVisibility.get(key) != Visibility.HIDDEN || processChunkUnload(key));
        } catch (final Exception e) {
            LOGGER.error("Failed to unload chunk entities", e);
        }
        ci.cancel();
    }

    @Inject(
        method = "addEntity",
        at = @At(
            value = "HEAD"
        )
    )
    <T extends EntityAccess> void preAddEntity(T entityAccess, boolean fromDisk, CallbackInfoReturnable<Boolean> cir) {
        if (entityAccess instanceof final Entity entity) {
            // Assembly can create ships that aren't loaded this tick.
            final Ship ship = VSGameUtilsKt.getShipManagingPos(entity.level(), VectorConversionsMCKt.toJOML(entity.position()));
            if (ship != null) {
                VSEntityManager.INSTANCE.getHandler(entity).freshEntityInShipyard(entity, ship);
                if (!fromDisk && entity.level() instanceof ServerLevel server
                    && VSGameUtilsKt.isBlockInShipyard(server, entity.blockPosition())) {
                    final ChunkPos chunk = entity.chunkPosition();
                    if (chunkVisibility.get(chunk.toLong()) != Visibility.HIDDEN || chunksToUnload.contains(chunk.toLong())) return;
                    final var loaded = server.getChunkSource().getChunkNow(chunk.x, chunk.z);
                    if (loaded != null && loaded.getFullStatus().isOrAfter(FullChunkStatus.FULL)) {
                        updateChunkStatus(chunk, Visibility.TRACKED);
                    }
                }
            }
        }
    }
}
