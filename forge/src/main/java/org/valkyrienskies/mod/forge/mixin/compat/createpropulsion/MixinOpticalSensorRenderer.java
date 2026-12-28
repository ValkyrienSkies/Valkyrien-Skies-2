package org.valkyrienskies.mod.forge.mixin.compat.createpropulsion;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.deltasf.createpropulsion.optical_sensors.rendering.OpticalSensorRenderer", remap = false)
public abstract class MixinOpticalSensorRenderer {

    @ModifyArg(method = "shouldRender", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/culling/Frustum;isVisible(Lnet/minecraft/world/phys/AABB;)Z",
        remap = true), require = 0)
    private AABB vs$worldBounds(final AABB bounds) {
        return VSGameUtilsKt.transformRenderAABBToWorld(Minecraft.getInstance().level, bounds);
    }
}
