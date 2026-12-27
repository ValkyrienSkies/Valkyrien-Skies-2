package org.valkyrienskies.mod.forge.mixin.compat.create;

import com.simibubi.create.content.fluids.hosePulley.HosePulleyFluidHandler;
import com.simibubi.create.content.fluids.transfer.FluidDrainingBehaviour;
import com.simibubi.create.content.fluids.transfer.FluidFillingBehaviour;
import com.simibubi.create.foundation.fluid.SmartFluidTank;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.internal.world.VsiFluidBucket;
import org.valkyrienskies.mod.common.fluid.HoseWater;

@Mixin(value = HosePulleyFluidHandler.class, remap = false)
public abstract class MixinHosePulleyFluidHandler {
    @Shadow private SmartFluidTank internalTank;
    @Shadow private FluidDrainingBehaviour drainer;
    @Shadow private FluidFillingBehaviour filler;
    @Shadow private Supplier<BlockPos> rootPosGetter;
    @Shadow private Supplier<Boolean> predicate;

    @Inject(method = "getFluidInTank", at = @At("HEAD"), cancellable = true)
    private void vs$storedWater(final int tank, final CallbackInfoReturnable<FluidStack> cir) {
        if (tank == 0 && internalTank.isEmpty() && predicate.get()
            && HoseWater.available(drainer.blockEntity, rootPosGetter.get())) {
            cir.setReturnValue(new FluidStack(Fluids.WATER, 1000));
        }
    }

    @Inject(method = "drainInternal", at = @At("HEAD"), cancellable = true)
    private void vs$drainWater(final int maxDrain, final FluidStack resource, final FluidAction action,
        final CallbackInfoReturnable<FluidStack> cir) {
        if (maxDrain <= 0 || !internalTank.isEmpty() || !predicate.get()) return;
        final int amount = Math.min(maxDrain, 1000);
        final FluidStack drained = new FluidStack(Fluids.WATER, amount);
        if (resource != null && !drained.isFluidEqual(resource)) return;
        if (1000 - amount > internalTank.getCapacity()) return;

        try (VsiFluidBucket bucket = HoseWater.reserve(drainer.blockEntity, rootPosGetter.get())) {
            if (bucket == null) return;
            if (action.execute()) {
                if (amount < 1000) internalTank.setFluid(new FluidStack(Fluids.WATER, 1000 - amount));
                bucket.commit();
                filler.counterpartActed();
            }
            cir.setReturnValue(drained);
        }
    }
}
