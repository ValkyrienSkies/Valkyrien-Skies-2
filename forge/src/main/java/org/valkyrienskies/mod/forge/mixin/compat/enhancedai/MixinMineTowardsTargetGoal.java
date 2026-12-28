package org.valkyrienskies.mod.forge.mixin.compat.enhancedai;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "insane96mcp.enhancedai.modules.mobs.miner.MineTowardsTargetGoal")
public abstract class MixinMineTowardsTargetGoal {
    @Shadow(remap = false) @Final private Mob miner;

    @WrapOperation(method = {"canContinueToUse", "m_8045_"}, require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distSqr(Lnet/minecraft/core/Vec3i;)D"))
    private double vs$miningDistance(final BlockPos block, final Vec3i from, final Operation<Double> original) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(miner.level(), block);
        if (ship == null) return original.call(block, from);
        return VSGameUtilsKt.toWorldCoordinates(ship, Vec3.atCenterOf(block)).distanceToSqr(Vec3.atCenterOf(from));
    }

    @WrapOperation(method = "fillTargetBlocks", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getY()I"))
    private int vs$miningHeight(final BlockPos block, final Operation<Integer> original) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(miner.level(), block);
        if (ship == null) return original.call(block);
        return Mth.floor(VSGameUtilsKt.toWorldCoordinates(ship, Vec3.atCenterOf(block)).y);
    }

    @WrapOperation(method = {"tick", "m_8037_"}, require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/LookControl;setLookAt(DDD)V"))
    private void vs$lookAtBlock(final LookControl control, final double x, final double y, final double z,
        final Operation<Void> original) {
        final Vec3 target = VSGameUtilsKt.toWorldCoordinates(miner.level(), new Vec3(x, y, z));
        original.call(control, target.x, target.y, target.z);
    }
}
