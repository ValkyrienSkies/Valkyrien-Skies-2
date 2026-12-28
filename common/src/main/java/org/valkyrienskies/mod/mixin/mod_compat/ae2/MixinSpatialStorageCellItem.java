package org.valkyrienskies.mod.mixin.mod_compat.ae2;

import appeng.core.definitions.AEBlocks;
import appeng.spatial.SpatialStoragePlot;
import appeng.spatial.SpatialStoragePlotManager;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.compat.ae2.SpatialShipTransfer;

@Pseudo
@Mixin(targets = "appeng.items.storage.SpatialStorageCellItem", remap = false)
public abstract class MixinSpatialStorageCellItem {
    @Shadow public abstract int getAllocatedPlotId(ItemStack stack);

    @Inject(method = "doSpatialTransition", at = @At(value = "INVOKE",
        target = "Lappeng/spatial/SpatialStoragePlotManager;setLastTransition(ILappeng/spatial/TransitionInfo;)V"),
        cancellable = true)
    private void vs$checkShips(final ItemStack stack, final ServerLevel level, final BlockPos min, final BlockPos max,
        final int playerId, final CallbackInfoReturnable<Boolean> ci, @Local final SpatialStoragePlot plot,
        @Share("transfer") final LocalRef<Runnable> transfer) {
        final SpatialStoragePlotManager manager = SpatialStoragePlotManager.INSTANCE;
        final Runnable plan = SpatialShipTransfer.prepare(level, min.offset(1, 1, 1), manager.getLevel(),
            plot.getOrigin(), plot.getSize(), AEBlocks.MATRIX_FRAME.block().defaultBlockState());
        if (plan == null) {
            if (getAllocatedPlotId(stack) != plot.getId()) manager.freePlot(plot.getId(), false);
            ci.setReturnValue(false);
        } else {
            transfer.set(plan);
        }
    }

    @Inject(method = "doSpatialTransition", at = @At("RETURN"))
    private void vs$moveShips(final CallbackInfoReturnable<Boolean> ci,
        @Share("transfer") final LocalRef<Runnable> transfer) {
        if (ci.getReturnValueZ() && transfer.get() != null) transfer.get().run();
    }
}
