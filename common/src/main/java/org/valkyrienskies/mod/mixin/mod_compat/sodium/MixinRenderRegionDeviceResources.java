package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.compat.sodium.ShipRegionArenas;

/**
 * Starts a ship region's arenas small; see {@link ShipRegionArenas}. Applies to every arena the constructor creates:
 * the geometry arena, and on Embeddium the index arena too.
 */
@Mixin(value = RenderRegion.DeviceResources.class, remap = false)
public abstract class MixinRenderRegionDeviceResources {
    @ModifyArg(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lme/jellysquid/mods/sodium/client/gl/arena/GlBufferArena;<init>(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;IILme/jellysquid/mods/sodium/client/gl/arena/staging/StagingBuffer;)V"
        ),
        index = 1,
        require = 1
    )
    private int vs$shipRegionCapacity(final int capacity) {
        return ShipRegionArenas.initialCapacity(capacity);
    }
}
