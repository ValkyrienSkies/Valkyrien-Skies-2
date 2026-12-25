package org.valkyrienskies.mod.mixin.feature.mixed_distances;

import net.minecraft.core.Vec3i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.util.MixedDistanceTracker;

@Mixin(Vec3i.class)
public abstract class MixinVec3i {
    @Inject(method = {"distToCenterSqr(DDD)D", "distToLowCornerSqr"}, at = @At("HEAD"))
    private void vs$checkDistance(final double x, final double y, final double z, final CallbackInfoReturnable<Double> cir) {
        final Vec3i self = (Vec3i) (Object) this;
        MixedDistanceTracker.check(self.getX(), self.getZ(), x, z);
    }

    @Inject(method = "distManhattan", at = @At("HEAD"))
    private void vs$checkManhattan(final Vec3i other, final CallbackInfoReturnable<Integer> cir) {
        final Vec3i self = (Vec3i) (Object) this;
        MixedDistanceTracker.check(self.getX(), self.getZ(), other.getX(), other.getZ());
    }
}
