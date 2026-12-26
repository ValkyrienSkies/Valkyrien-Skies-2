package org.valkyrienskies.mod.mixin.mod_compat.refurbished_furniture;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.mrcrayfish.furniture.refurbished.client.LinkHandler", remap = false)
public abstract class MixinLinkHandler {
    @Shadow private BlockPos lastNodePos;
    @Shadow @Final private Set<BlockPos> sourcePositions;

    @ModifyExpressionValue(
        method = "performLinkRaycast",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getCenter()Lnet/minecraft/world/phys/Vec3;",
            remap = true),
        require = 0
    )
    private Vec3 vs$pickEndpoint(Vec3 pos) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, pos);
    }

    @ModifyExpressionValue(
        method = "getLinkEnd",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)"
            + "Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private Vec3 vs$freeEndpoint(Vec3 end) {
        return lastNodePos == null ? end
            : VSGameUtilsKt.toShipRenderCoordinates(Minecraft.getInstance().level, lastNodePos.getCenter(), end);
    }

    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", remap = true),
        require = 0
    )
    private void vs$placePreview(PoseStack pose, double x, double y, double z, Operation<Void> original) {
        ClientShip ship = VSClientGameUtils.getClientShip(x, y, z);
        if (ship == null) {
            original.call(pose, x, y, z);
        } else {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, x, y, z, 0, 0, 0);
        }
    }

    @ModifyExpressionValue(
        method = "renderPowerableArea",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getEyePosition(F)"
            + "Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private Vec3 vs$areaEye(Vec3 eye) {
        return sourcePositions.isEmpty() ? eye : VSGameUtilsKt.toShipRenderCoordinates(
            Minecraft.getInstance().level, sourcePositions.iterator().next().getCenter(), eye);
    }

    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE",
            target = "Lcom/mrcrayfish/furniture/refurbished/client/LinkHandler;drawTexturedBox"),
        require = 0
    )
    private void vs$drawArea(@Coerce Object handler, PoseStack pose, VertexConsumer vertices, AABB box,
        Operation<Void> original) {
        final Vec3 center = box.getCenter();
        final ClientShip ship = VSClientGameUtils.getClientShip(center.x, center.y, center.z);
        if (ship == null) {
            original.call(handler, pose, vertices, box);
            return;
        }
        pose.pushPose();
        try {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose,
                center.x, center.y, center.z, 0, 0, 0);
            original.call(handler, pose, vertices, box.move(-center.x, -center.y, -center.z));
        } finally {
            pose.popPose();
        }
    }
}
