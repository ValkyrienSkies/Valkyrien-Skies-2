package org.valkyrienskies.mod.mixin.mod_compat.theatrical;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(targets = {
    "dev.imabad.theatrical.client.blockentities.FixtureRenderer$1",
    "dev.imabad.theatrical.client.blockentities.FresnelRenderer$1",
    "dev.imabad.theatrical.client.blockentities.LEDPanelRenderer$1",
    "dev.imabad.theatrical.client.blockentities.MovingLightRenderer$1",
    "dev.imabad.theatrical.client.blockentities.MovingWashRenderer$1"
})
public class MixinFixtureRenderer {
    @ModifyExpressionValue(
        method = "render",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/Vec3;atLowerCornerOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;")
    )
    private Vec3 vs$beamOrigin(final Vec3 pos, @Share("ship") final LocalRef<ClientShip> ship) {
        final ClientShip owner = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        ship.set(owner);
        return owner == null ? pos : ValkyrienSkies.positionToWorld(owner.getRenderTransform(), pos);
    }

    @WrapOperation(
        method = "render",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", ordinal = 0)
    )
    private void vs$beamPose(final PoseStack stack, final double x, final double y, final double z,
        final Operation<Void> original, @Share("ship") final LocalRef<ClientShip> ship) {
        original.call(stack, x, y, z);
        if (ship.get() == null) return;

        final var transform = ship.get().getRenderTransform();
        stack.mulPose(new Quaternionf(transform.getRotation()));
        final Vector3dc scale = transform.getScaling();
        stack.scale((float) scale.x(), (float) scale.y(), (float) scale.z());
    }

    @WrapMethod(method = "getPos", remap = false)
    private Vec3 vs$beamCenter(final float partialTick, final Operation<Vec3> original) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, original.call(partialTick));
    }
}
