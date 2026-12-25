package org.valkyrienskies.mod.mixin.feature.shipyard_entities;

import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.hooks.VSGameEvents.EntitySectionSetShip;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext.ProjectedBox;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.mixinducks.world.OfShip;

@Mixin(EntitySection.class)
public class MixinEntitySection implements OfShip {

    @Unique
    private Ship ofShip;

    @Override
    public Ship getShip() {
        return ofShip;
    }

    @Override
    public void setShip(final Ship ship) {
        this.ofShip = ship;
        if (ship != null) VSGameEvents.INSTANCE.getEntitySectionSetShip().emit(new EntitySectionSetShip(EntitySection.class.cast(this), ship));
    }

    @ModifyVariable(
        method = {
            "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;",
            "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;"
        },
        at = @At("HEAD"),
        ordinal = 0,
        argsOnly = true)
    private AABB vs$moveQueryToShip(final AABB area) {
        if (ofShip == null || ShipyardEntityQueryContext.isShipSpaceQuery(area)
            || ShipyardEntityQueryContext.isUnbounded(area)) return area;
        if (area instanceof ProjectedBox projected) {
            final AABB local = projected.localBounds(ofShip.getId());
            if (local != null) return local;
        }
        return VectorConversionsMCKt.toMinecraft(
            VectorConversionsMCKt.toJOML(area).transform(ofShip.getWorldToShip()));
    }
}
