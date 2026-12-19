package org.valkyrienskies.mod.mixin.feature.falling_block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.util.FallingBlockSupport;

@Mixin(FallingBlockEntity.class)
public abstract class MixinFallingBlockEntity {
    @WrapOperation(
        method = "fall",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z")
    )
    private static boolean vs$startFromCellCentre(final Level level, final Entity entity, final Operation<Boolean> original,
        @Local(argsOnly = true) final BlockPos pos) {
        FallingBlockSupport.INSTANCE.startFromCellCentre(level, pos, entity);
        return original.call(level, entity);
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/FallingBlockEntity;onGround()Z")
    )
    private boolean vs$landed(final FallingBlockEntity self, final Operation<Boolean> original) {
        return original.call(self) && FallingBlockSupport.INSTANCE.landed(self);
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/FallingBlock;isFree(Lnet/minecraft/world/level/block/state/BlockState;)Z")
    )
    private boolean vs$landingFreeOnShip(final BlockState below, final Operation<Boolean> original, @Local final BlockPos blockPos) {
        final Boolean free = FallingBlockSupport.INSTANCE.isFreeOnShip(FallingBlockEntity.class.cast(this).level(), blockPos);
        return free != null ? free : original.call(below);
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/FallingBlockEntity;blockPosition()Lnet/minecraft/core/BlockPos;", ordinal = 0)
    )
    private BlockPos vs$landingPos(final FallingBlockEntity self, final Operation<BlockPos> original) {
        // vanilla asks for the landing cell before it asks whether the block is on the ground
        final Ship ship = self.onGround() ? FallingBlockSupport.INSTANCE.landingShip(self) : null;
        return ship != null ? FallingBlockSupport.INSTANCE.landingCell(self, ship) : original.call(self);
    }
}
