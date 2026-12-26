package org.valkyrienskies.mod.mixin.feature.get_entities;

import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext.ProjectedBox;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(Level.class)
public class MixinLevel {

    @ModifyVariable(
        method = {
            "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"
        },
        at = @At("HEAD"),
        argsOnly = true
    )
    private AABB vs$moveQueryToWorld(final AABB area) {
        if (!Double.isFinite(area.getSize()) || ShipyardEntityQueryContext.isShipSpaceQuery(area)
            || ShipyardEntityQueryContext.isWorldOnlyQuery(area)) return area;
        final var bounds = VectorConversionsMCKt.toJOML(area);
        final Ship ship = VSGameUtilsKt.getShipManagingBounds(Level.class.cast(this), bounds);
        return ship == null ? area : new ProjectedBox(ship.getId(), area, bounds.transform(ship.getShipToWorld()));
    }
}
