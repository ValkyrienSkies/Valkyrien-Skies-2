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
        final Operation<Void> original, @Local(argsOnly = true) final Player player) {
        original.call(modifier, level, pos);
        final Vec3 origin = player != null && pos.equals(player.blockPosition()) ? player.position() : pos.getCenter();
        VSGameUtilsKt.transformToNearbyShipsAndWorld(level, origin.x, origin.y, origin.z,
            tempInfluenceMaximumDist(), (double x, double y, double z) -> {
                original.call(modifier, level, BlockPos.containing(x, y, z));
            });
    }
}
