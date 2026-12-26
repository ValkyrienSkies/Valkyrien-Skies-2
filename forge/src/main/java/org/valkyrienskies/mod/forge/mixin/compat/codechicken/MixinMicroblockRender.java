package org.valkyrienskies.mod.forge.mixin.compat.codechicken;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderHighlightEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "codechicken.microblock.client.MicroblockRender", remap = false)
public abstract class MixinMicroblockRender {
    @Unique
    private static ClientShip vs$ship(final BlockHitResult hit) {
        return VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, hit.getBlockPos());
    }

    @WrapOperation(
        method = "onDrawHighlight",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", remap = true),
        require = 0
    )
    private static void vs$previewPose(final PoseStack pose, final double x, final double y, final double z,
        final Operation<Void> original, final RenderHighlightEvent.Block event) {
        final BlockHitResult hit = event.getTarget();
        final ClientShip ship = vs$ship(hit);
        if (ship == null) {
            original.call(pose, x, y, z);
            return;
        }
        final BlockPos pos = hit.getBlockPos();
        VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, pos.getX(), pos.getY(), pos.getZ(),
            -x, -y, -z);
    }

    @ModifyExpressionValue(
        method = "onDrawHighlight",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/event/RenderHighlightEvent$Block;"
            + "getTarget()Lnet/minecraft/world/phys/BlockHitResult;"),
        require = 0
    )
    private static BlockHitResult vs$localHit(final BlockHitResult hit) {
        return RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, hit, false);
    }

    @ModifyExpressionValue(
        method = "renderHighlight*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/BlockHitResult;getLocation()"
            + "Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private static Vec3 vs$gridOffset(final Vec3 point, @Local(argsOnly = true) final BlockHitResult hit) {
        return vs$ship(hit) == null ? point : point.subtract(Vec3.atLowerCornerOf(hit.getBlockPos()));
    }

    @ModifyArg(
        method = "renderHighlight*",
        at = @At(value = "INVOKE", target = "Lcodechicken/lib/vec/Matrix4;translate(Lnet/minecraft/core/Vec3i;)"
            + "Lcodechicken/lib/vec/Matrix4;"),
        require = 0
    )
    private static Vec3i vs$placementOffset(final Vec3i pos, @Local(argsOnly = true) final BlockHitResult hit) {
        return vs$ship(hit) == null ? pos : pos.subtract(hit.getBlockPos());
    }
}
