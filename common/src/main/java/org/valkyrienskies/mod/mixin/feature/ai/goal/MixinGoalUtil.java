package org.valkyrienskies.mod.mixin.feature.ai.goal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.ai.util.GoalUtils;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.util.ShipPathfindingUtils;
import org.valkyrienskies.mod.util.FluidStateManager;
import org.valkyrienskies.mod.common.fluid.ShipFluidStateQueries;

@Mixin(GoalUtils.class)
public class MixinGoalUtil {

    @WrapOperation(
        method = "isSolid",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"
        )
    )
    private static BlockState vs$getBlockStateIsSolid(
        Level instance, BlockPos blockPos, Operation<BlockState> original) {
        BlockState originalState = original.call(instance, blockPos);
        if (originalState.isSolid()) return originalState;
        Iterable<Vector3d> candidates = ValkyrienSkies.positionToNearbyShips(instance, blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5);
        for (Vector3d candidate : candidates) {
            BlockPos candidatePos = BlockPos.containing(ValkyrienSkies.toMinecraft(candidate));
            BlockState candidateState = instance.getBlockState(candidatePos);
            if (candidateState.isSolid()) {
                return candidateState;
            }
        }
        return originalState;
    }

    @WrapOperation(
        method = "isWater",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"
        )
    )
    private static FluidState vs$getFluidStateIsWater(
        Level instance, BlockPos blockPos, Operation<FluidState> original) {
        FluidState originalState = original.call(instance, blockPos);
        final var controlled = ShipFluidStateQueries.at(instance, blockPos);
        if (controlled != null) return controlled.fluid();
        if (originalState.is(FluidTags.WATER)) return originalState;
        final FluidStateManager.QueryCache queryCache = new FluidStateManager.QueryCache();
        final BlockPos.MutableBlockPos candidatePos = new BlockPos.MutableBlockPos();
        Iterable<Vector3d> candidates = ValkyrienSkies.positionToNearbyShips(instance, blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5);
        for (Vector3d candidate : candidates) {
            candidatePos.set(
                net.minecraft.util.Mth.floor(candidate.x()),
                net.minecraft.util.Mth.floor(candidate.y()),
                net.minecraft.util.Mth.floor(candidate.z())
            );
            FluidState candidateState = ShipPathfindingUtils.getShipAwareFluidState(instance, candidatePos, queryCache);
            if (candidateState.is(FluidTags.WATER)) {
                return candidateState;
            }
        }
        return originalState;
    }
}
