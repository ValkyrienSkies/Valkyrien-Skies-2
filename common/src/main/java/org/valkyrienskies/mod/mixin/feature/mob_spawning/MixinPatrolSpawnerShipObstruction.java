package org.valkyrienskies.mod.mixin.feature.mob_spawning;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

// Patrol members are placed by checking only the world block at their feet, so a member could land inside a ship.
@Mixin(PatrolSpawner.class)
public abstract class MixinPatrolSpawnerShipObstruction {

    @WrapOperation(
        method = "spawnPatrolMember",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/NaturalSpawner;isValidEmptySpawnBlock(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;Lnet/minecraft/world/entity/EntityType;)Z"
        )
    )
    private boolean vs$clearOfShips(
        final BlockGetter level, final BlockPos pos, final BlockState state, final FluidState fluid,
        final EntityType<?> type, final Operation<Boolean> original
    ) {
        if (!original.call(level, pos, state, fluid, type)) return false;
        return !(level instanceof LevelReader reader) || ShipAwareCollisionUtil.isSpawnPosClearOfShips(reader, pos, type);
    }
}
