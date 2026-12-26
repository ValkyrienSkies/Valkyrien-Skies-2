package org.valkyrienskies.mod.forge.mixin.compat.legendarysurvivaloverhaul;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.fluid.ShipFluidInteraction;

@Pseudo
@Mixin(targets = "sfiomn.legendarysurvivaloverhaul.common.capabilities.wetness.WetnessCapability", remap = false)
public abstract class MixinWetnessCapability {
    @WrapOperation(
        method = "tickUpdate",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;", remap = true),
        require = 0
    )
    private FluidState vs$fluidAtPlayer(final Level level, final BlockPos pos, final Operation<FluidState> original,
        @Local(argsOnly = true) final Player player) {
        final FluidState state = original.call(level, pos);
        if (!ShipFluidInteraction.hasShips(level)) return state;
        final Vec3 point = player.position().add(0.0, pos.getY() - player.getBlockY() + 0.01, 0.0);
        final var sample = ShipFluidInteraction.samplePoint(level, point);
        if (!sample.insideDomain()) return state;
        if (sample.fluid() == null) return Fluids.EMPTY.defaultFluidState();
        return state.getType().isSame(sample.fluid()) ? state : sample.fluid().defaultFluidState();
    }
}
