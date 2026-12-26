package org.valkyrienskies.mod.forge.mixin.compat.fairylights;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Pseudo
@Mixin(targets = "me.paulf.fairylights.client.ClientEventHandler", remap = false)
public abstract class MixinClientEventHandler {
    @WrapOperation(method = "getHitConnection*", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/client/ClientEventHandler;collectFasteners"), require = 0)
    private static Set<Object> vs$includeShipFasteners(final Level level, final AABB bounds,
        final Operation<Set<Object>> original) {
        final Set<Object> fasteners = original.call(level, bounds);
        if (!(level instanceof ClientLevel client)) return fasteners;
        final var search = VectorConversionsMCKt.toJOML(bounds);
        for (final ClientShip ship : VSGameUtilsKt.getRenderShipsIntersecting(client, search)) {
            final var hull = ship.getShipAABB();
            if (hull == null) continue;
            final AABB local = VectorConversionsMCKt.toMinecraft(
                VectorConversionsMCKt.toJOML(bounds).transform(ship.getRenderTransform().getWorldToShip()));
            final AABB region = new AABB(hull.minX(), hull.minY(), hull.minZ(), hull.maxX() + 1,
                hull.maxY() + 1, hull.maxZ() + 1).inflate(1);
            if (region.intersects(local)) fasteners.addAll(original.call(level, local.intersect(region)));
        }
        return fasteners;
    }
}
