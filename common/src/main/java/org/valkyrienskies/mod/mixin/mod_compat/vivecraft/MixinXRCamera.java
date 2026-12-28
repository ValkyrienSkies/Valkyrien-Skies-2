package org.valkyrienskies.mod.mixin.mod_compat.vivecraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.mixinducks.mod_compat.vivecraft.XRCameraDuck;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.render.XRCamera", remap = false)
public abstract class MixinXRCamera implements XRCameraDuck {
    @Unique
    private boolean vs$xrPass;

    @ModifyExpressionValue(method = "*", at = @At(value = "INVOKE",
        target = "Lorg/vivecraft/client_xr/render_pass/RenderPassType;isVanilla()Z"), require = 0)
    private boolean vs$trackCameraPass(final boolean vanilla) {
        this.vs$xrPass = !vanilla;
        return vanilla;
    }

    @Override
    public boolean vs$isXRPass() {
        return this.vs$xrPass;
    }
}
