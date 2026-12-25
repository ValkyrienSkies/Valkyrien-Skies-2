package org.valkyrienskies.mod.forge.mixin.compat.legendarysurvivaloverhaul;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "sfiomn.legendarysurvivaloverhaul.common.temperature.BlockModifier", remap = false)
public abstract class MixinBlockModifier {
    @Shadow
    public abstract int tempInfluenceMaximumDist();

    @WrapOperation(
        method = "getWorldInfluence",
        at = @At(value = "INVOKE", target = "Lsfiomn/legendarysurvivaloverhaul/common/temperature/BlockModifier;doBlocksAndFluidsRoutine(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V"),
        require = 0
    )
    private void vs$includeShipSources(@Coerce final Object modifier, final Level level, final BlockPos pos,
        final Operation<Void> original) {
        original.call(modifier, level, pos);
        VSGameUtilsKt.transformToNearbyShipsAndWorld(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
            tempInfluenceMaximumDist(), (double x, double y, double z) -> {
                original.call(modifier, level, BlockPos.containing(x, y, z));
            });
    }
}
