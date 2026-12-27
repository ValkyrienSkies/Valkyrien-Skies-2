package org.valkyrienskies.mod.fabric.mixin.compat.create;

import com.simibubi.create.content.fluids.hosePulley.HosePulleyFluidHandler;
import com.simibubi.create.content.fluids.transfer.FluidDrainingBehaviour;
import com.simibubi.create.content.fluids.transfer.FluidFillingBehaviour;
import com.simibubi.create.foundation.fluid.SmartFluidTank;
import io.github.fabricators_of_create.porting_lib.fluids.FluidStack;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.internal.world.VsiFluidBucket;
import org.valkyrienskies.mod.common.fluid.HoseWater;
import org.valkyrienskies.mod.fabric.compat.create.HoseBucketTransfer;

@Mixin(value = HosePulleyFluidHandler.class, remap = false)
public abstract class MixinHosePulleyFluidHandler {
    @Shadow private SmartFluidTank internalTank;
    @Shadow private FluidDrainingBehaviour drainer;
    @Shadow private FluidFillingBehaviour filler;
    @Shadow private Supplier<BlockPos> rootPosGetter;
    @Shadow private Supplier<Boolean> predicate;

    @Inject(method = "getResource()Lnet/fabricmc/fabric/api/transfer/v1/fluid/FluidVariant;",
        at = @At("HEAD"), cancellable = true)
    private void vs$storedWater(final CallbackInfoReturnable<FluidVariant> cir) {
        if (internalTank.isEmpty() && predicate.get() && HoseWater.available(drainer.blockEntity, rootPosGetter.get())) {
            cir.setReturnValue(FluidVariant.of(Fluids.WATER));
        }
    }

    @Inject(method = "getAmount", at = @At("HEAD"), cancellable = true)
    private void vs$waterAmount(final CallbackInfoReturnable<Long> cir) {
        if (internalTank.isEmpty() && predicate.get() && HoseWater.available(drainer.blockEntity, rootPosGetter.get())) {
            cir.setReturnValue(FluidConstants.BUCKET);
        }
    }

    @Inject(method = "extract(Lnet/fabricmc/fabric/api/transfer/v1/fluid/FluidVariant;JLnet/fabricmc/fabric/api/transfer/v1/transaction/TransactionContext;)J",
        at = @At("HEAD"), cancellable = true)
    private void vs$drainWater(final FluidVariant resource, final long maxAmount, final TransactionContext transaction,
        final CallbackInfoReturnable<Long> cir) {
        if (maxAmount <= 0 || !internalTank.isEmpty() || !predicate.get()
            || !FluidVariant.of(Fluids.WATER).equals(resource)) return;
        final long amount = Math.min(maxAmount, FluidConstants.BUCKET);
        final long leftover = FluidConstants.BUCKET - amount;
        if (leftover > internalTank.getCapacity()) return;
        final VsiFluidBucket bucket = HoseWater.reserve(drainer.blockEntity, rootPosGetter.get());
        if (bucket == null) return;
        new HoseBucketTransfer(bucket, transaction);
        if (leftover > 0) internalTank.setFluid(new FluidStack(resource, leftover), transaction);
        filler.counterpartActed(transaction);
        cir.setReturnValue(amount);
    }
}
