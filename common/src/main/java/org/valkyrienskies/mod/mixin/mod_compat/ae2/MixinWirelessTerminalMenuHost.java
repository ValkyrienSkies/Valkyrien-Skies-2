package org.valkyrienskies.mod.mixin.mod_compat.ae2;

import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.implementations.menuobjects.ItemMenuHost;
import appeng.api.util.DimensionalBlockPos;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "appeng.helpers.WirelessTerminalMenuHost", remap = false)
public abstract class MixinWirelessTerminalMenuHost {

    @Inject(method = "getWapSqDistance", at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$wirelessDistance(final IWirelessAccessPoint accessPoint, final CallbackInfoReturnable<Double> cir) {
        final DimensionalBlockPos location = accessPoint.getLocation();
        final Player player = ((ItemMenuHost) (Object) this).getPlayer();
        final BlockPos pos = location.getPos();
        if (location.getLevel() != player.level() || !VSGameUtilsKt.isBlockInShipyard(player.level(), pos)) {
            return;
        }
        final double distance = VSGameUtilsKt.squaredDistanceToInclShips(player, pos.getX(), pos.getY(), pos.getZ());
        final double range = accessPoint.getRange();
        cir.setReturnValue(distance < range * range && accessPoint.isActive() ? distance : Double.MAX_VALUE);
    }
}
