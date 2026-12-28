package org.valkyrienskies.mod.mixin.mod_compat.refurbished_furniture;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSClientGameUtils;

@Pseudo
@Mixin(targets = "com.mrcrayfish.furniture.refurbished.client.renderer.blockentity.ElectricBlockEntityRenderer",
    remap = false)
public abstract class MixinElectricBlockEntityRenderer {
    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V", remap = true),
        require = 0
    )
    private static void vs$placeNode(PoseStack pose, float x, float y, float z, Operation<Void> original,
        @Local BlockPos pos) {
        ClientShip ship = VSClientGameUtils.getClientShip(pos.getX(), pos.getY(), pos.getZ());
        if (ship == null) {
            original.call(pose, x, y, z);
        } else {
            VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), pose,
                pos.getX(), pos.getY(), pos.getZ(), 0, 0, 0);
        }
    }
}
