package org.valkyrienskies.mod.mixin.feature.transform_particles;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour.BlockStateBase;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.client.ShipParticleCarry;

@Mixin(Level.class)
public class MixinLevel {

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void carriedParticleBlock(final BlockPos pos, final CallbackInfoReturnable<BlockState> cir) {
        if (ShipParticleCarry.active(this)) {
            cir.setReturnValue(ShipParticleCarry.at(pos, Level::getBlockState, BlockStateBase::isAir));
        }
    }

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void carriedParticleFluid(final BlockPos pos, final CallbackInfoReturnable<FluidState> cir) {
        if (ShipParticleCarry.active(this)) {
            cir.setReturnValue(ShipParticleCarry.at(pos, Level::getFluidState, FluidState::isEmpty));
        }
    }
}
