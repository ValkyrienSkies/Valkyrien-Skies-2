package org.valkyrienskies.mod.mixin.mod_compat.immersive_paintings;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.ShipDraggingMath;

@Pseudo
@Mixin(targets = "immersive_paintings.item.ImmersivePaintingItem", remap = false)
public abstract class MixinImmersivePaintingItem {
    @ModifyExpressionValue(
        method = "*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getYRot()F", remap = true),
        require = 0
    )
    private float vs$localYaw(float yaw, UseOnContext context) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(context.getLevel(), context.getClickedPos());
        return ship == null ? yaw : (float) Math.toDegrees(ShipDraggingMath.yawToShip(ship.getTransform().getRotation(), yaw));
    }
}
