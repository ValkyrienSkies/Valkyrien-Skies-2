package org.valkyrienskies.mod.mixin.feature.mob_spawning;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

// A spawner tests each candidate's box with level.noCollision, which only reads world chunks, so a world spawner next
// to a ship could spawn into the hull. Also covers non-mob entities and mobs whose checkSpawnObstruction skips super.
@Mixin(BaseSpawner.class)
public abstract class MixinBaseSpawnerShipObstruction {

    @WrapOperation(
        method = "serverTick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;noCollision(Lnet/minecraft/world/phys/AABB;)Z"
        )
    )
    private boolean vs$noCollisionIncludingShips(
        final ServerLevel level, final AABB aabb, final Operation<Boolean> original
    ) {
        return original.call(level, aabb) && ShipAwareCollisionUtil.noShipCollision(level, aabb);
    }
}
