package org.valkyrienskies.mod.forge.mixin.compat.powergrid;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.world.MappedShipHit;
import org.valkyrienskies.mod.forge.compat.powergrid.PowerGridCompat;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.electricity.wire.WireItem", remap = false)
public abstract class MixinWireItem {
    @ModifyExpressionValue(
        method = "useOn",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;pick(DFZ)"
            + "Lnet/minecraft/world/phys/HitResult;", remap = true),
        require = 0
    )
    private static HitResult vs$terminalHit(final HitResult hit) {
        return hit instanceof MappedShipHit mapped ? mapped.getLocal() : hit;
    }

    @Inject(
        method = {"connect", "mergeWires"},
        at = @At(value = "INVOKE", target = "Lorg/patryk3211/powergrid/electricity/wire/WireItem;"
            + "alternateWirePlacement(Lnet/minecraft/world/entity/player/Player;)Z"),
        cancellable = true, require = 0
    )
    private static void vs$checkPath(final CallbackInfoReturnable<InteractionResultHolder<?>> cir,
        @Local(argsOnly = true) final Level level, @Local(ordinal = 0) final Vec3 a, @Local(ordinal = 1) final Vec3 b) {
        if (!PowerGridCompat.canConnect(level, BlockPos.containing(a), BlockPos.containing(b))) {
            cir.setReturnValue(InteractionResultHolder.fail(null));
        }
    }
}
