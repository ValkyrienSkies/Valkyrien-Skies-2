package org.valkyrienskies.mod.forge.mixin.compat.chunkanimator;

import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.RenderChunk;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "lumien.chunkanimator.handler.AnimationHandler", remap = false)
public abstract class MixinAnimationHandler {
    @Shadow @Final private WeakHashMap<RenderChunk, ?> timeStamps;

    @Inject(method = "setOrigin", at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$skipShipChunk(final RenderChunk chunk, final BlockPos origin, final CallbackInfo ci) {
        final ClientLevel level = Minecraft.getInstance().level;
        if (level != null && VSGameUtilsKt.isBlockInShipyard(level, origin)) {
            timeStamps.remove(chunk);
            ci.cancel();
        }
    }
}
