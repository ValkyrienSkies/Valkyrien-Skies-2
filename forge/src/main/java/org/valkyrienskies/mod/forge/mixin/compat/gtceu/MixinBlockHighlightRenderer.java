package org.valkyrienskies.mod.forge.mixin.compat.gtceu;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.client.renderer.BlockHighlightRenderer", remap = false)
public abstract class MixinBlockHighlightRenderer {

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
