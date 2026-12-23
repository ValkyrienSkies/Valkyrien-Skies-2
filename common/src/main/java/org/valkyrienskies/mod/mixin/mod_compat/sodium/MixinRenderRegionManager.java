package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterators;
import it.unimi.dsi.fastutil.objects.ReferenceCollection;
import me.jellysquid.mods.sodium.client.gl.arena.staging.StagingBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.sodium.ShipRegionArenas;

/**
 * Looks for render regions to free every sixteenth frame instead of every frame. The search visits every region there is,
 * and each ship in the shipyard has at least one of its own.
 */
@Mixin(value = RenderRegionManager.class, remap = false)
public abstract class MixinRenderRegionManager {
    @Unique private int vs$frame;

    @Shadow @Final private Long2ReferenceOpenHashMap<RenderRegion> regions;

    @Shadow
    public abstract StagingBuffer getStagingBuffer();

    /** A ship region's buffer is every ship region's; see {@link ShipRegionArenas#refreshAll}. */
    @WrapOperation(method = "uploadMeshes(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;Lme/jellysquid/mods/sodium/client/render/chunk/region/RenderRegion;Ljava/util/Collection;)V",
        at = @At(value = "INVOKE",
            target = "Lme/jellysquid/mods/sodium/client/render/chunk/region/RenderRegion;refresh(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;)V"),
        require = 1)
    private void vs$refreshShipRegions(final RenderRegion region, final CommandList commandList, final Operation<Void> original) {
        if (ShipRegionArenas.isShared(region.getResources().getGeometryArena())) {
            ShipRegionArenas.refreshAll(regions.values(), commandList);
        } else {
            original.call(region, commandList);
        }
    }

    @Inject(method = "delete", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/gl/arena/staging/StagingBuffer;delete(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;)V"),
        require = 1)
    private void vs$deleteShipVertices(final CommandList commandList, final CallbackInfo ci) {
        ShipRegionArenas.deleteShared(getStagingBuffer(), commandList);
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/objects/ReferenceCollection;iterator()Lit/unimi/dsi/fastutil/objects/ObjectIterator;"))
    private ObjectIterator<?> vs$searchSometimes(
        final ReferenceCollection<?> regions,
        final Operation<ObjectIterator<?>> original) {
        if ((vs$frame++ & 15) != 0) return ObjectIterators.EMPTY_ITERATOR;
        return original.call(regions);
    }
}
