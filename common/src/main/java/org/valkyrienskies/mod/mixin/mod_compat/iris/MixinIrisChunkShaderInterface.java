package org.valkyrienskies.mod.mixin.mod_compat.iris;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingState;

@Pseudo
@Mixin(
    targets = "net.irisshaders.iris.compat.sodium.impl.shader_overrides.IrisChunkShaderInterface",
    remap = false
)
public abstract class MixinIrisChunkShaderInterface {
    @Inject(method = "setupState", at = @At("RETURN"))
    private void vs$bindTerrainLighting(final CallbackInfo ci) {
        IrisTerrainLightingState.bind(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
    }
}
