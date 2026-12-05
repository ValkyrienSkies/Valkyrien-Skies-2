package org.valkyrienskies.mod.mixin.feature.mob_spawning.per_mob;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

// IronGolem.checkSpawnObstruction doesn't call super, so MixinMobSpawnObstruction never sees it. Villagers summon golems
// through SpawnUtil.trySpawnMob, which relies on this check alone to keep the golem out of blocks.
@Mixin(IronGolem.class)
public abstract class MixinIronGolemShipSpawn {

    @ModifyReturnValue(method = "checkSpawnObstruction", at = @At("RETURN"))
    private boolean vs$clearOfShips(final boolean original, final LevelReader level) {
        if (!original || !(level instanceof Level fullLevel)) return original;
        return ShipAwareCollisionUtil.noShipCollision(fullLevel, ((IronGolem) (Object) this).getBoundingBox());
    }
}
