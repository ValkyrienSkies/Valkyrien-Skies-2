package org.valkyrienskies.mod.mixin.feature.ladders;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.mixin.accessors.entity.EntityAccessor;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity extends Entity {

    @Shadow
    public abstract boolean onClimbable();

    @Shadow
    public abstract Optional<BlockPos> getLastClimbablePos();

    @Unique
    private boolean isModifyingClimbable = false;

    public MixinLivingEntity(final EntityType<?> entityType, final Level level) {
        super(entityType, level);
    }

    @ModifyExpressionValue(method = "handleOnClimbable", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/LivingEntity;getFeetBlockState()Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState vs$climbedBlock(final BlockState original) {
        final BlockPos pos = getLastClimbablePos().orElse(null);
        return pos != null && VSGameUtilsKt.isBlockInShipyard(level(), pos) ? level().getBlockState(pos) : original;
    }

    @Inject(
        at = @At("TAIL"),
        method = "onClimbable",
        cancellable = true
    )
    private void onClimbableMixin(final CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) {
            if (isModifyingClimbable) {
                return;
            }

            isModifyingClimbable = true;

            final Vec3 pos = this.position();

            final double origX = pos.x;
            final double origY = pos.y;
            final double origZ = pos.z;

            final EntityAccessor thisAsAccessor = (EntityAccessor) this;
            final BlockPos originalBlockPosition = thisAsAccessor.getBlockPosition();

            // We add 0.1 to the y coordinate because otherwise slight precision issues in transforming to the ship
            // can cause this to be run with the block _below_ the players feet, making them unable to start climbing
            // until they jump. But adding 0.5 is too much, because it then prevents them from automatically getting
            // _off_ the ladder at the top. 0.1 works for both situations.
            VSGameUtilsKt.transformToNearbyShipsAndWorld(this.level(), origX, origY+0.1, origZ, 1, (x, y, z) -> {

                // Only run this if we haven't modified cir yet
                if (cir.getReturnValue() != Boolean.TRUE) {
                    // Modify the block position, then check if we can climb ladders
                    final BlockPos shipLocalPos = BlockPos.containing(Mth.floor(x), Mth.floor(y), Mth.floor(z));
                    thisAsAccessor.setBlockPosition(shipLocalPos);
                    final BlockState shipLocalState = this.level().getBlockState(shipLocalPos);
                    thisAsAccessor.setFeetBlockState(shipLocalState != null ? shipLocalState : Blocks.AIR.defaultBlockState());
                    if (onClimbable()) {
                        cir.setReturnValue(true);
                    }
                }

            });
            // Restore the original block position
            thisAsAccessor.setBlockPosition(originalBlockPosition);
            final BlockState restoredState = this.level().getBlockState(originalBlockPosition);
            thisAsAccessor.setFeetBlockState(restoredState != null ? restoredState : Blocks.AIR.defaultBlockState());
            isModifyingClimbable = false;
        }
    }
}
