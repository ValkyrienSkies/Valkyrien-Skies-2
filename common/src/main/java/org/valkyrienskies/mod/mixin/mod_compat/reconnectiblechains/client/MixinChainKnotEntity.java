package org.valkyrienskies.mod.mixin.mod_compat.reconnectiblechains.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.entity.ChainKnotEntity", remap = false)
public abstract class MixinChainKnotEntity {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;", remap = true),
        require = 0)
    private AABB vs$holderBounds(Entity holder, Operation<AABB> original) {
        final AABB box = original.call(holder);
        final var owner = VSGameUtilsKt.getShipManaging(Entity.class.cast(this));
        final var source = VSGameUtilsKt.getShipManaging(holder);
        if (owner == source) return box;
        final var bounds = VectorConversionsMCKt.toJOML(box);
        if (source instanceof ClientShip ship) bounds.transform(ship.getRenderTransform().getShipToWorld());
        if (owner instanceof ClientShip ship) bounds.transform(ship.getRenderTransform().getWorldToShip());
        return VectorConversionsMCKt.toMinecraft(bounds);
    }

    @ModifyExpressionValue(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0)
    private Vec3 vs$holderPosition(Vec3 pos) {
        return vs$toKnotSpace(pos);
    }

    @Unique
    private Vec3 vs$toKnotSpace(Vec3 pos) {
        final Entity knot = Entity.class.cast(this);
        return CompatUtil.INSTANCE.toRenderSpaceOf(knot.level(), pos, VSGameUtilsKt.getShipManaging(knot));
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getY()D", remap = true), require = 0)
    private double vs$holderHeight(Entity holder, Operation<Double> original) {
        final Vec3 pos = holder.position();
        final Vec3 local = vs$toKnotSpace(pos);
        return local == pos ? original.call(holder) : local.y;
    }
}
