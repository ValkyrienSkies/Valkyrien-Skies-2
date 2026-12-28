package org.valkyrienskies.mod.mixin.feature.mob_spawning;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

// Siege zombies are placed on the world heightmap with only the monster spawn rules checked, which don't see ship
// blocks, so a zombie could be placed inside a ship hovering over the village.
@Mixin(VillageSiege.class)
public abstract class MixinVillageSiegeShipObstruction {

    @WrapOperation(
        method = "findRandomSpawnPos",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/monster/Monster;checkMonsterSpawnRules(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/entity/MobSpawnType;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)Z"
        )
    )
    private boolean vs$clearOfShips(
        final EntityType<? extends Monster> type, final ServerLevelAccessor level, final MobSpawnType spawnType,
        final BlockPos pos, final RandomSource random, final Operation<Boolean> original
    ) {
        return original.call(type, level, spawnType, pos, random)
            && ShipAwareCollisionUtil.isSpawnPosClearOfShips(level, pos, type);
    }
}
