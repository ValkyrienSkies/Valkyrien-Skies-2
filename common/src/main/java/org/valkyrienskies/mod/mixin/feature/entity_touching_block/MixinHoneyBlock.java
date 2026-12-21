package org.valkyrienskies.mod.mixin.feature.entity_touching_block;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HoneyBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipHoney;
import org.valkyrienskies.mod.mixinducks.world.level.block.ShipTouchableBlock;

@Mixin(HoneyBlock.class)
public class MixinHoneyBlock implements ShipTouchableBlock {
    // Only y needs changing, as the x and z checks always pass between world and shipyard positions
    @ModifyExpressionValue(
        method = "isSlidingDown",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getY()D")
    )
    private double useShipSlidingY(final double y, @Local(argsOnly = true) final BlockPos pos,
        @Local(argsOnly = true) final Entity entity) {
        return ShipHoney.INSTANCE.slidingY(y, pos, entity);
    }

    // Honey is inset on every face but the bottom, so only the bottom is touched from outside
    @Override
    public void vs$touchedOnShip(final BlockState state, final Level level, final BlockPos pos, final Entity entity) {
        if (ShipHoney.INSTANCE.isBottomWall(level, pos)) state.entityInside(level, pos, entity);
    }
}
