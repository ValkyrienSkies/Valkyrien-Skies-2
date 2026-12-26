package org.valkyrienskies.mod.mixin.mod_compat.chunksfadein;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;

@Pseudo
@Mixin(targets = "com.koteinik.chunksfadein.core.Fader", remap = false)
public abstract class MixinFader {
    @Shadow private float fadeCoeff;
    @Shadow private float animationProgress;

    @Inject(method = "<init>(IIFF)V", at = @At("RETURN"), require = 0)
    private void vs$skipShipAnimation(final int x, final int z, final float fadeRate, final float animationRate,
        final CallbackInfo ci) {
        if (VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(x, z)) {
            fadeCoeff = 1.0F;
            animationProgress = 1.0F;
        }
    }
}
