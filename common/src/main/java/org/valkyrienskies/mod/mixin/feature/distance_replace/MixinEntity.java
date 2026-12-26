package org.valkyrienskies.mod.mixin.feature.distance_replace;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

/**
 * Replaces all distance checks to include ships
 *
 * @author ewoudje
 */
@Mixin(Entity.class)
public class MixinEntity {

    @Inject(method = "distanceTo", at = @At("HEAD"), cancellable = true)
    private void preDistanceTo(final Entity entity, final CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(Mth.sqrt((float) (Entity.class.cast(this)).distanceToSqr(entity)));
    }

    @ModifyReturnValue(method = "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D", at = @At("RETURN"))
    private double vs$distanceToPoint(final double original, final Vec3 vec) {
        return vs$shipDistance(original, vec.x, vec.y, vec.z);
    }

    @ModifyReturnValue(method = "distanceToSqr(DDD)D", at = @At("RETURN"))
    private double vs$distanceToCoordinates(final double original, final double x, final double y, final double z) {
        return vs$shipDistance(original, x, y, z);
    }

    @Unique
    private double vs$shipDistance(final double original, final double x, final double y, final double z) {
        final Entity entity = Entity.class.cast(this);
        if (entity.getVehicle() == null && VSGameUtilsKt.getAllShips(entity.level()).isEmpty()) {
            return original;
        }
        return VSGameUtilsKt.squaredDistanceToInclShips(entity, x, y, z);
    }
}
