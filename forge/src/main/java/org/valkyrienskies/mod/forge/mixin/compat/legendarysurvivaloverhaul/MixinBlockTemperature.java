package org.valkyrienskies.mod.forge.mixin.compat.legendarysurvivaloverhaul;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = {
    "sfiomn.legendarysurvivaloverhaul.common.temperature.BlockModifier",
    "sfiomn.legendarysurvivaloverhaul.common.capabilities.temperature.TemperatureCapability"
}, remap = false)
public abstract class MixinBlockTemperature {
    @WrapOperation(
        method = {"getWorldInfluence", "refreshBlocks"},
        at = @At(value = "INVOKE", target = "Lsfiomn/legendarysurvivaloverhaul/common/temperature/BlockModifier;calculate(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)F"),
        require = 0
    )
    private float vs$includeShipTemperature(@Coerce final Object modifier, final Level level, final BlockPos pos,
        final Operation<Float> original, @Local(argsOnly = true) final Player player) {
        final float[] influence = {original.call(modifier, level, pos)};
        final Vec3 origin = player != null && pos.equals(player.blockPosition()) ? player.position() : pos.getCenter();
        final int radius = ((BlockModifierAccessor) modifier).vs$tempInfluenceMaximumDist();
        VSGameUtilsKt.transformToNearbyShipsAndWorld(level, origin.x, origin.y, origin.z, radius,
            (double x, double y, double z) -> {
                influence[0] += original.call(modifier, level, BlockPos.containing(x, y, z));
            });
        return influence[0];
    }
}
