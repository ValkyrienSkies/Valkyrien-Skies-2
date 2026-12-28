package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = "vazkii.psi.api.spell.SpellContext", remap = false)
public abstract class MixinSpellContext implements ShipSpellContext {

    @Shadow public Entity focalPoint;

    @Override
    public Entity vs$getFocalPoint() {
        return focalPoint;
    }

    @WrapOperation(
        method = "isInRadius(DDD)Z",
        at = @At(value = "INVOKE", target = "Lvazkii/psi/api/internal/MathHelper;pointDistanceSpace(DDDDDD)D"),
        require = 0
    )
    private double vs$spellDistance(final double x, final double y, final double z, final double fx,
        final double fy, final double fz, final Operation<Double> original) {
        final Vec3 target = VSGameUtilsKt.toWorldCoordinates(focalPoint.level(), new Vec3(x, y, z));
        return original.call(target.x, target.y, target.z, fx, fy, fz);
    }
}
