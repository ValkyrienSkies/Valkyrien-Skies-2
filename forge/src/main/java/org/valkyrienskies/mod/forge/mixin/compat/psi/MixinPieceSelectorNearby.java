package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = "vazkii.psi.common.spell.selector.entity.PieceSelectorNearby", remap = false)
public abstract class MixinPieceSelectorNearby {
    @WrapOperation(
        method = "execute",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;intersect("
            + "Lnet/minecraft/world/phys/AABB;)Lnet/minecraft/world/phys/AABB;", remap = true),
        require = 0
    )
    private AABB vs$centerOnShip(final AABB area, final AABB limit, final Operation<AABB> original,
        @Coerce final Object context) {
        final Vec3 center = area.getCenter();
        final var level = ((ShipSpellContext) context).vs$getFocalPoint().level();
        final Vec3 world = VSGameUtilsKt.toWorldCoordinates(level, center);
        return original.call(world == center ? area : area.move(world.subtract(center)), limit);
    }
}
