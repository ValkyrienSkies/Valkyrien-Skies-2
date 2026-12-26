package org.valkyrienskies.mod.fabric.mixin.compat.sodium;

import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;

import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import net.minecraft.client.renderer.RenderType;

@Mixin(value = SodiumWorldRenderer.class, remap = false, priority = 1100)
public abstract class MixinSodiumWorldRenderer {
    @Shadow
    private RenderSectionManager renderSectionManager;

    @Inject(method = "drawChunkLayer", at = @At("HEAD"))
    private void beforeChunkLayer(RenderType renderLayer, ChunkRenderMatrices matrices, double x, double y, double z,
            CallbackInfo ci) {
        SodiumCompat.renderShipsFirst(renderSectionManager, renderLayer, matrices, x, y, z);
    }

    @Inject(method = "drawChunkLayer", at = @At("TAIL"))
    private void afterChunkLayer(RenderType renderLayer, @Coerce Object transforms, double x, double y, double z,
        CallbackInfo ci) {
        final ChunkRenderMatrices matrices = transforms instanceof PoseStack stack
            ? ChunkRenderMatrices.from(stack) : (ChunkRenderMatrices) transforms;
        SodiumCompat.renderShips(renderSectionManager, renderLayer, matrices, x, y, z);
    }
}
