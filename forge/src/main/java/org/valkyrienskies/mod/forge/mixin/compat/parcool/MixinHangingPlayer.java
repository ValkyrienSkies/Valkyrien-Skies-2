package org.valkyrienskies.mod.forge.mixin.compat.parcool;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.forge.compat.parcool.ShipGrip;

@Pseudo
@Mixin(targets = {
    "com.alrex.parcool.common.action.impl.HangDown",
    "com.alrex.parcool.common.action.impl.HangOn",
    "com.alrex.parcool.common.action.impl.ClingToCliff"
}, remap = false)
public abstract class MixinHangingPlayer {
    @Inject(method = "onWorkingTickInLocalClient", at = @At("HEAD"), require = 0)
    private void vs$followGrip(final CallbackInfo ci) {
        ShipGrip.follow(Minecraft.getInstance().player);
    }
}
