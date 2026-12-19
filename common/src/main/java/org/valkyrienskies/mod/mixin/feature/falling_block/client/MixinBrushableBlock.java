package org.valkyrienskies.mod.mixin.feature.falling_block.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.FallingBlockSupport;

// On a ship, dust shows when the tilt leaves the block unsupported, and falls from its face toward world down
@Mixin(BrushableBlock.class)
public abstract class MixinBrushableBlock {
    @WrapOperation(
        method = "animateTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/FallingBlock;isFree(Lnet/minecraft/world/level/block/state/BlockState;)Z")
    )
    private boolean vs$unsupportedOnShip(final BlockState below, final Operation<Boolean> original,
        @Local(argsOnly = true) final Level level, @Local(argsOnly = true) final BlockPos pos) {
        final Boolean free = FallingBlockSupport.INSTANCE.isFreeOnShip(level, pos);
        return free != null ? free : original.call(below);
    }

    @WrapOperation(
        method = "animateTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V")
    )
    private void vs$dustBelowOnShip(final Level level, final ParticleOptions options, final double x, final double y,
        final double z, final double dx, final double dy, final double dz, final Operation<Void> original,
        @Local(argsOnly = true) final BlockPos pos, @Local(argsOnly = true) final RandomSource random) {
        final Vector3d dust = FallingBlockSupport.INSTANCE.dustPoint(level, pos, random);
        if (dust == null) {
            original.call(level, options, x, y, z, dx, dy, dz);
        } else {
            original.call(level, options, dust.x, dust.y, dust.z, dx, dy, dz);
        }
    }
}
