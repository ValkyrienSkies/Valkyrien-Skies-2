package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.jellysquid.mods.sodium.client.gl.arena.staging.StagingBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.compat.sodium.ShipRegionArenas;

/** Marks the construction of a ship region's GPU buffers; see {@link ShipRegionArenas}. */
@Mixin(value = RenderRegion.class, remap = false)
public abstract class MixinRenderRegion {
    @Shadow
    public abstract int getChunkX();

    @Shadow
    public abstract int getChunkZ();

    @WrapOperation(
        method = "createResources",
        at = @At(value = "NEW", target = "me/jellysquid/mods/sodium/client/render/chunk/region/RenderRegion$DeviceResources"),
        require = 1
    )
    private RenderRegion.DeviceResources vs$shipRegionResources(final CommandList commandList,
        final StagingBuffer stagingBuffer, final Operation<RenderRegion.DeviceResources> original) {
        ShipRegionArenas.setCreatingShipRegion(ShipRegionArenas.isShipRegion(getChunkX(), getChunkZ()));
        try {
            return original.call(commandList, stagingBuffer);
        } finally {
            ShipRegionArenas.setCreatingShipRegion(false);
        }
    }
}
