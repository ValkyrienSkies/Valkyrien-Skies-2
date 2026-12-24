package org.valkyrienskies.mod.mixin.client.renderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.CompassItemPropertyFunction;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(CompassItemPropertyFunction.class)
public abstract class MixinCompassItemPropertyFunction {
    @ModifyExpressionValue(method = "getAngleFromEntityToPos", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/phys/Vec3;atCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 vs$worldTarget(final Vec3 center, final Entity entity) {
        return entity.level() instanceof ClientLevel level ? VSGameUtilsKt.toWorldRenderCoordinates(level, center) : center;
    }

    @ModifyExpressionValue(method = "isValidCompassTargetPos", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D"))
    private double vs$targetDistance(final double distance, final Entity entity, final GlobalPos target) {
        if (!(entity.level() instanceof ClientLevel level)) return distance;
        final Vec3 center = target.pos().getCenter();
        final Vec3 world = VSGameUtilsKt.toWorldRenderCoordinates(level, center);
        return world == center ? distance : world.distanceToSqr(entity.position());
    }
}
