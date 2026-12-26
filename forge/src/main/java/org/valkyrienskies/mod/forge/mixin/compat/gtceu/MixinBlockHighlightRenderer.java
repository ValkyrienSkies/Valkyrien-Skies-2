package org.valkyrienskies.mod.forge.mixin.compat.gtceu;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.function.Function;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.client.renderer.BlockHighlightRenderer", remap = false)
public abstract class MixinBlockHighlightRenderer {

    @Inject(
        method = "renderBlockHighlight",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;disableDepthTest()V"),
        require = 0
    )
    private static void vs$positionShipIcon(final PoseStack pose, final Camera camera, final BlockHitResult hit,
        final MultiBufferSource buffers, final float partialTick, final CallbackInfo ci,
        @Local final LocalRef<Vector3fc> center, @Local final LocalRef<Vec3> cameraPos) {
        final BlockPos pos = hit.getBlockPos();
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        if (ship != null) {
            final Vec3 view = cameraPos.get();
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, pos.getX(), pos.getY(),
                pos.getZ(), view.x, view.y, view.z);
            center.set(new Vector3f(0.5f));
            cameraPos.set(Vec3.ZERO);
        }
    }

    @WrapOperation(
        method = "renderBlockHighlight",
        at = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/client/renderer/BlockHighlightRenderer;drawGridOverlays("
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;"
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/BlockHitResult;Ljava/util/function/Function;)V"),
        require = 0
    )
    private static void vs$drawShipGrid(final PoseStack pose, final MultiBufferSource buffers, final Vec3 camera,
        final BlockHitResult hit, final Function<Direction, ?> icons, final Operation<Void> original) {
        final BlockPos pos = hit.getBlockPos();
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        if (ship == null) {
            original.call(pose, buffers, camera, hit, icons);
            return;
        }
        final BlockHitResult local = RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, hit, false);
        final Vec3 offset = local.getLocation().subtract(Vec3.atLowerCornerOf(pos));
        final BlockHitResult relative = new BlockHitResult(offset, local.getDirection(), BlockPos.ZERO, local.isInside());
        pose.pushPose();
        try {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, pos.getX(), pos.getY(),
                pos.getZ(), camera.x, camera.y, camera.z);
            original.call(pose, buffers, Vec3.ZERO, relative, icons);
        } finally {
            pose.popPose();
        }
    }
}
