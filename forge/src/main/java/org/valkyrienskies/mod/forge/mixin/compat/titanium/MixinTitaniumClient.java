package org.valkyrienskies.mod.forge.mixin.compat.titanium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.client.event.RenderHighlightEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.hrznstudio.titanium.TitaniumClient", remap = false)
public abstract class MixinTitaniumClient {

    @WrapOperation(
        method = "blockOverlayEvent",
        at = @At(value = "INVOKE", target = "Lcom/hrznstudio/titanium/TitaniumClient;drawShape"),
        require = 0
    )
    private static void vs$drawShipShape(final PoseStack pose, final VertexConsumer consumer, final VoxelShape shape,
        final double x, final double y, final double z, final float red, final float green, final float blue,
        final float alpha, final Operation<Void> original, @Local(argsOnly = true) final RenderHighlightEvent.Block event) {
        final BlockPos pos = event.getTarget().getBlockPos();
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        if (ship == null) {
            original.call(pose, consumer, shape, x, y, z, red, green, blue, alpha);
            return;
        }
        final Vec3 camera = event.getCamera().getPosition();
        pose.pushPose();
        try {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose, pos.getX(), pos.getY(),
                pos.getZ(), camera.x, camera.y, camera.z);
            original.call(pose, consumer, shape, 0.0, 0.0, 0.0, red, green, blue, alpha);
        } finally {
            pose.popPose();
        }
    }
}
