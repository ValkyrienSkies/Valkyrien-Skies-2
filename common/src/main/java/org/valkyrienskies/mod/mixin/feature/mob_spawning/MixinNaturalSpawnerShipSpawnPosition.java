package org.valkyrienskies.mod.mixin.feature.mob_spawning;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

// isSpawnPositionOk only reads world blocks, so ship blocks at the same place are invisible to it. Raids, cats and
// wandering traders choose their spawn position with it and never check the mob's box afterwards, so they could put a
// mob inside a ship's hull to suffocate.
@Mixin(NaturalSpawner.class)
public abstract class MixinNaturalSpawnerShipSpawnPosition {

    @ModifyReturnValue(method = "isSpawnPositionOk", at = @At("RETURN"))
    private static boolean vs$clearOfShips(
        final boolean original,
        final SpawnPlacements.Type placement, final LevelReader level, final BlockPos pos, final EntityType<?> type
    ) {
        if (!original) return false;
        return ShipAwareCollisionUtil.isSpawnPosClearOfShips(level, pos, type);
    }
}
