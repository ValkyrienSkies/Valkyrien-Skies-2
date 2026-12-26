package org.valkyrienskies.mod.forge.mixin.compat.sodium;

import org.embeddedt.embeddium.render.ShaderModBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import org.valkyrienskies.mod.common.config.VSGameConfig;

@Mixin(value = ShaderModBridge.class, remap = false)
public abstract class MixinShaderModBridge {
    @Inject(method = "emulateLegacyColorBrightnessFormat", at = @At("HEAD"), cancellable = true)
    private static void useLegacyColorBrightnessFormat(final CallbackInfoReturnable<Boolean> cir) {
        // A shader pack drawing terrain gets the colour format Oculus asks for; the VS chunk programs that need
        // the legacy one are not in use then.
        if (org.valkyrienskies.mod.compat.sodium.shader.VsVertexFlagPacker.irisOwnsTerrain) {
            return;
        }
        if (!VSGameConfig.CLIENT.getDynamicShipBiomeTinting() && !VSGameConfig.CLIENT.getDynamicShipLighting() && !VSGameConfig.CLIENT.getBetterVanillaShipShading()) {
            return;
        }
        cir.setReturnValue(true);
    }
}
