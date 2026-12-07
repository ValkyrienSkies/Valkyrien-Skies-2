package org.valkyrienskies.mod.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.render.batched.DistantShips;

@Mixin(OptionInstance.class)
public abstract class MixinOptionInstance {
    @Inject(
        method = "set",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V",
            shift = At.Shift.AFTER
        )
    )
    private void vs$onRenderDistanceChanged(final Object value, final CallbackInfo ci) {
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null && (Object) this == minecraft.options.renderDistance()) {
            DistantShips.markViewDistanceDirty();
        }
    }
}
