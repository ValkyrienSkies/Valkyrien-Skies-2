package org.valkyrienskies.mod.mixin.mod_compat.botania;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "vazkii.botania.client.render.entity.BaseSparkRenderer", remap = false)
public abstract class MixinBaseSparkRenderer {
    @Inject(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;cameraOrientation()Lorg/joml/Quaternionf;",
        remap = true), require = 0)
    private void vs$faceCamera(@Coerce final Entity spark, final float yaw, final float tick, final PoseStack stack,
        final MultiBufferSource buffers, final int light, final CallbackInfo ci) {
        if (VSGameUtilsKt.getShipManaging(spark) instanceof ClientShip ship) {
            stack.mulPose(new Quaternionf(ship.getRenderTransform().getShipToWorldRotation()).invert());
        }
    }
}
