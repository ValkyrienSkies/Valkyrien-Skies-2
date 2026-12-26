package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.compat.powergrid.PowerGridCompat;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.utility.BlockTrace", remap = false)
public abstract class MixinBlockTrace {
    @Inject(method = "findPathWithState", at = @At("HEAD"), cancellable = true, require = 0)
    private static void vs$limitTrace(final CallbackInfoReturnable<?> cir, @Local(argsOnly = true) final Level level,
        @Local(argsOnly = true, ordinal = 0) final Vec3 from, @Local(argsOnly = true, ordinal = 1) final Vec3 to) {
        if (!PowerGridCompat.canConnect(level, BlockPos.containing(from), BlockPos.containing(to))) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "alignPosition", at = @At("HEAD"), cancellable = true, require = 0)
    private static void vs$alignPosition(final Vec3 pos, final CallbackInfoReturnable<Vec3> cir) {
        cir.setReturnValue(new Vec3(Math.round(pos.x * 16) / 16.0 - 0.03125,
            Math.round(pos.y * 16) / 16.0 - 0.03125, Math.round(pos.z * 16) / 16.0 - 0.03125));
    }
}
