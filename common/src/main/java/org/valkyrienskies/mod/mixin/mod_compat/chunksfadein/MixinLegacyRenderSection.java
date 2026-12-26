package org.valkyrienskies.mod.mixin.mod_compat.chunksfadein;

import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;

@Mixin(value = RenderSection.class, priority = 900, remap = false)
public abstract class MixinLegacyRenderSection {
    @Unique private static final float[] VS_NO_OFFSET = new float[3];

    @Shadow public abstract int getCenterX();
    @Shadow public abstract int getCenterZ();

    @Dynamic
    @Inject(method = {"incrementFadeCoeff(J)F", "getFadeCoeff()F"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$skipShipFade(final CallbackInfoReturnable<Float> cir) {
        if (vs$isShipSection()) cir.setReturnValue(1.0F);
    }

    @Dynamic
    @Inject(method = {"incrementAnimationOffset(J)[F", "getAnimationOffset()[F"}, at = @At("HEAD"),
        cancellable = true, require = 0)
    private void vs$skipShipAnimation(final CallbackInfoReturnable<float[]> cir) {
        if (vs$isShipSection()) cir.setReturnValue(VS_NO_OFFSET);
    }

    @Unique
    private boolean vs$isShipSection() {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(getCenterX() >> 4, getCenterZ() >> 4);
    }
}
