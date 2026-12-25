package org.valkyrienskies.mod.mixin.feature.screen_distance_check;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = {
    "cofh.core.common.inventory.FluidFilterMenu",
    "cofh.core.common.inventory.ItemFilterMenu",
    "com.hbm.inventory.container.ContainerPneumoStorageAccess"
}, remap = false)
public abstract class MixinTileMenus {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D", remap = true),
        require = 0)
    private double vs$distanceToTile(final BlockPos pos, final Position point, final Operation<Double> original,
        @Local(argsOnly = true) final Player player) {
        if (!VSGameUtilsKt.isBlockInShipyard(player.level(), pos)) return original.call(pos, point);
        return VSGameUtilsKt.squaredDistanceToInclShips(player, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }
}
