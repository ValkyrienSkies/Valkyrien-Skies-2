package org.valkyrienskies.mod.mixin.feature.mixed_distances;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.util.MixedDistanceTracker;

@Mixin(AABB.class)
public abstract class MixinAABB {
    @Inject(method = "distanceToSqr", at = @At("HEAD"))
    private void vs$checkDistance(final Vec3 point, final CallbackInfoReturnable<Double> cir) {
        final AABB box = (AABB) (Object) this;
        MixedDistanceTracker.check((box.minX + box.maxX) * 0.5, (box.minZ + box.maxZ) * 0.5, point.x, point.z);
    }
}
