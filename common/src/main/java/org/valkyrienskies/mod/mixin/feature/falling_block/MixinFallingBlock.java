package org.valkyrienskies.mod.mixin.feature.falling_block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.FallingBlockSupport;

@Mixin({FallingBlock.class, BrushableBlock.class})
public abstract class MixinFallingBlock {
    // On a ship a falling block falls unless its solid neighbours hold it within 45° of world down.
    // They count together, so two or more can hold a block tipped onto a corner when none can alone.
    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/FallingBlock;isFree(Lnet/minecraft/world/level/block/state/BlockState;)Z")
    )
    private boolean vs$unsupportedOnShip(final BlockState below, final Operation<Boolean> original,
        @Local(argsOnly = true) final ServerLevel level, @Local(argsOnly = true) final BlockPos pos) {
        final Boolean free = FallingBlockSupport.INSTANCE.isFreeOnShip(level, pos);
        return free != null ? free : original.call(below);
    }
}
