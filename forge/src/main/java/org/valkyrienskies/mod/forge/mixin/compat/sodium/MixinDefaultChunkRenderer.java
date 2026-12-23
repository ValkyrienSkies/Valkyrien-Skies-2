package org.valkyrienskies.mod.forge.mixin.compat.sodium;

import me.jellysquid.mods.sodium.client.gl.device.MultiDrawBatch;
import me.jellysquid.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.sodium.ShipIndirectDraw;

/** Tells ShipIndirectDraw which side of a section each draw is of. Embeddium's signature of it. */
@Mixin(value = DefaultChunkRenderer.class, remap = false)
public abstract class MixinDefaultChunkRenderer {
    @Inject(method = "addDrawCommands", at = @At("HEAD"))
    private static void vs$noteSides(final MultiDrawBatch batch, final long pMeshData, final int mask,
        final int indexPointerMask, final CallbackInfo ci) {
        ShipIndirectDraw.sides(batch.size, mask);
    }
}
