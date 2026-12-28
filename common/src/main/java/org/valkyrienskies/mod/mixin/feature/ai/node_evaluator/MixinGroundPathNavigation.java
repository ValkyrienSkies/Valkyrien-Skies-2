package org.valkyrienskies.mod.mixin.feature.ai.node_evaluator;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.primitives.AABBd;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.ShipPathfindingUtils;

@Mixin(GroundPathNavigation.class)
public abstract class MixinGroundPathNavigation extends PathNavigation {

    public MixinGroundPathNavigation(final Mob mob, final Level level) {
        super(mob, level);
    }

    @Unique
    private static final ThreadLocal<AABBd> VS$PROBE = ThreadLocal.withInitial(AABBd::new);

    @WrapOperation(
        method = "createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"),
        slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isAir()Z", ordinal = 2))
    )
    private BlockState vs$checkShipSolidity(final Level level, final BlockPos pos, final Operation<BlockState> original) {
        final BlockState terrain = original.call(level, pos);
        if (!terrain.isAir() || !VSGameConfig.SERVER.getAiOnShips() || VSGameUtilsKt.getAllShips(level).isEmpty()) {
            return terrain;
        }
        final BlockPos local = ShipPathfindingUtils.findSupportingShipBlock(level,
            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        return local == null ? terrain : level.getBlockState(local);
    }

    @WrapOperation(
        method = "createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;isAir()Z",
            ordinal = 0
        )
    )
    private boolean vs$gateIsAirOnShip(
        final BlockState instance, final Operation<Boolean> original,
        @Local(argsOnly = true) final BlockPos pos
    ) {
        final boolean vanilla = original.call(instance);
        if (!vanilla || !VSGameConfig.SERVER.getAiOnShips()) return vanilla;
        final double x = pos.getX() + 0.5;
        final double y = pos.getY() + 0.5;
        final double z = pos.getZ() + 0.5;
        final AABBd probe = VS$PROBE.get().setMin(x, y - 2.0, z).setMax(x, y, z);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(this.level, probe)) {
            if (ship.getWorldAABB().containsPoint(x, y, z)) return false;
            if (ShipPathfindingUtils.findSupportingShipBlock(this.level, ship, x, y - 1.0, z) != null ||
                ShipPathfindingUtils.findSupportingShipBlock(this.level, ship, x, y - 2.0, z) != null) return false;
        }
        return true;
    }
}
