package org.valkyrienskies.mod.mixin.feature.piston_ship_push;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.PistonEntityPush;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @ModifyExpressionValue(method = "move", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;limitPistonMovement(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 vs$worldPistonMovement(final Vec3 limited) {
        return PistonEntityPush.worldMovement(Entity.class.cast(this), limited);
    }
}
