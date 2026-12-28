package org.valkyrienskies.mod.mixin.feature.mixed_distances;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.util.MixedDistanceTracker;

@Mixin(Vec3.class)
public abstract class MixinVec3 {
    @Inject(method = {"distanceTo", "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D"}, at = @At("HEAD"))
    private void vs$checkDistance(final Vec3 other, final CallbackInfoReturnable<Double> cir) {
        final Vec3 self = (Vec3) (Object) this;
        MixedDistanceTracker.check(self.x, self.z, other.x, other.z);
    }

    @Inject(method = "distanceToSqr(DDD)D", at = @At("HEAD"))
    private void vs$checkDistance(final double x, final double y, final double z, final CallbackInfoReturnable<Double> cir) {
        final Vec3 self = (Vec3) (Object) this;
        MixedDistanceTracker.check(self.x, self.z, x, z);
    }
}
