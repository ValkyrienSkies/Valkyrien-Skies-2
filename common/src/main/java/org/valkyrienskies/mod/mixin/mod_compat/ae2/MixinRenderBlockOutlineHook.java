package org.valkyrienskies.mod.mixin.mod_compat.ae2;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "appeng.hooks.RenderBlockOutlineHook", remap = false)
public abstract class MixinRenderBlockOutlineHook {

    @ModifyVariable(method = "replaceBlockOutline", at = @At("HEAD"), argsOnly = true, require = 0)
    private static BlockHitResult vs$localPartHit(final BlockHitResult hit) {
        return RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, hit, false);
    }

    @WrapOperation(
        method = "renderBoxes",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderShape("
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            + "Lnet/minecraft/world/phys/shapes/VoxelShape;DDDFFFF)V", remap = true),
        require = 0
    )
    private static void vs$partOutline(final PoseStack pose, final VertexConsumer vertices, final VoxelShape shape,
        final double x, final double y, final double z, final float red, final float green, final float blue,
        final float alpha, final Operation<Void> original, final PoseStack stack, final MultiBufferSource buffers,
        final Camera camera, final BlockPos pos) {
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        if (ship == null) {
            original.call(pose, vertices, shape, x, y, z, red, green, blue, alpha);
            return;
        }
        final Vec3 eye = camera.getPosition();
        pose.pushPose();
        try {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, pos.getX(), pos.getY(),
                pos.getZ(), eye.x, eye.y, eye.z);
            original.call(pose, vertices, shape, 0.0, 0.0, 0.0, red, green, blue, alpha);
        } finally {
            pose.popPose();
        }
    }
}
