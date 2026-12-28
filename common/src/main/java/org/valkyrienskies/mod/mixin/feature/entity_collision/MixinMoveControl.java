package org.valkyrienskies.mod.mixin.feature.entity_collision;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.common.util.ShipPathfindingUtils;
import org.valkyrienskies.mod.mixinducks.world.entity.ShipStepHeight;

@Mixin(MoveControl.class)
public class MixinMoveControl {

    @Shadow
    @Final
    protected Mob mob;

    @Shadow
    protected double wantedY;

    @Unique
    private boolean vs$pathClimbs() {
        final double stepY = mob.getY() + ShipStepHeight.get(mob);
        if (wantedY > stepY) return true;
        final var path = mob.getNavigation().getPath();
        if (path == null || path.isDone()) return false;
        final int next = path.getNextNodeIndex() + 1;
        return next < path.getNodeCount() && path.getNode(next).y > stepY;
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;")
    )
    private VoxelShape vs$insertShipCollisions(BlockState instance, BlockGetter blockGetter, BlockPos blockPos,
        Operation<VoxelShape> original) {
        VoxelShape originalShape = original.call(instance, this.mob.level(), blockPos);
        // For a ship-mounted mob the overlay would re-find the mob's own ship and fire
        // an endless step-up jump on its own deck.
        if (this.mob instanceof IEntityDraggingInformationProvider provider
            && provider.getDraggingInformation().isEntityBeingDraggedByAShip()) {
            return originalShape;
        }
        if (originalShape.isEmpty()) {
            if (mob.horizontalCollision && mob.onGround() && VSGameConfig.SERVER.getAiOnShips()
                && vs$pathClimbs() && ShipPathfindingUtils.hasShipCollision(mob.level(), mob,
                    mob.getBoundingBox().inflate(0.04, -0.02, 0.04))) {
                return Shapes.block();
            }
            Iterable<Vector3d> alternates = ValkyrienSkies.positionToNearbyShips(this.mob.level(), blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5);
            for (Vector3d alternate : alternates) {
                BlockPos alternatePos = BlockPos.containing(ValkyrienSkies.toMinecraft(alternate));
                BlockState alternateState = this.mob.level().getBlockState(alternatePos);
                if (!alternateState.isAir()) {
                    VoxelShape alternateShape = alternateState.getCollisionShape(this.mob.level(), alternatePos);
                    if (!alternateShape.isEmpty()) {
                        return alternateShape;
                    }
                }
            }
        }
        return originalShape;
    }
}

