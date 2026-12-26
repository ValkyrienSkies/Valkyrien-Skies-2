package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.electricity.wire.WirePreview", remap = false)
public abstract class MixinWirePreview {
    @WrapOperation(
        method = {"tick", "render", "distanceOverlay"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/HitResult;getLocation()"
            + "Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private static Vec3 vs$terminalPosition(final HitResult hit, final Operation<Vec3> original) {
        return hit instanceof BlockHitResult block
            ? RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, block, false).getLocation()
            : original.call(hit);
    }

    @WrapOperation(
        method = "render",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", remap = true),
        require = 0
    )
    private static void vs$wirePose(final PoseStack stack, final double x, final double y, final double z,
        final Operation<Void> original, @Local(argsOnly = true) final ClientLevel level,
        @Local(argsOnly = true) final Vec3 eye) {
        final Vec3 origin = eye.add(x, y, z);
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(level, origin);
        if (ship == null) {
            original.call(stack, x, y, z);
        } else {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), stack,
                origin.x, origin.y, origin.z, eye.x, eye.y, eye.z);
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
        target = "Lorg/patryk3211/powergrid/electricity/wire/HangingWireRenderer;renderFromPositions"), require = 0)
    private static void vs$hangingPreview(final PoseStack stack, final VertexConsumer vertices, final Vec3 a, final Vec3 b,
        final double length, final double sag, final double thickness, final int light, final int color,
        final Operation<Void> original, @Local(argsOnly = true) final ClientLevel level) {
        if (!vs$pushWirePose(level, stack, a)) {
            original.call(stack, vertices, a, b, length, sag, thickness, light, color);
            return;
        }
        try {
            original.call(stack, vertices, Vec3.ZERO, b.subtract(a), length, sag, thickness, light, color);
        } finally {
            stack.popPose();
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
        target = "Lorg/patryk3211/powergrid/electricity/wire/BlockWireRenderer;renderSegment"), require = 0)
    private static void vs$surfacePreview(final PoseStack stack, final VertexConsumer vertices, final int light,
        final int color, final Vec3 start, final Direction direction, final float thickness, final float length,
        final int faces, final Operation<Void> original, @Local(argsOnly = true) final ClientLevel level) {
        final boolean local = vs$pushWirePose(level, stack, start);
        try {
            original.call(stack, vertices, light, color, local ? Vec3.ZERO : start, direction, thickness, length, faces);
        } finally {
            if (local) stack.popPose();
        }
    }

    @Unique
    private static boolean vs$pushWirePose(final ClientLevel level, final PoseStack stack, final Vec3 start) {
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(level, start);
        if (ship == null) return false;
        stack.pushPose();
        VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), stack, start.x, start.y, start.z, 0, 0, 0);
        return true;
    }
}
