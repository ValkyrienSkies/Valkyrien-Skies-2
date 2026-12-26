package org.valkyrienskies.mod.mixin.feature.bed_fix;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayer extends Entity {

    public MixinServerPlayer(final EntityType<?> entityType, final Level level) {
        super(entityType, level);
    }

    @Inject(
        at = @At("TAIL"),
        method = "isReachableBedBlock",
        cancellable = true
    )
    private void isReachableBedBlock(final BlockPos blockPos, final CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) {
            final Vec3 center = Vec3.atBottomCenterOf(blockPos);
            VSGameUtilsKt.transformToNearbyShipsAndWorld(level(), center.x, center.y, center.z, 1, (x, y, z) -> {
                if (Math.abs(getX() - x) <= 3.0 && Math.abs(getY() - y) <= 2.0 && Math.abs(getZ() - z) <= 3.0) {
                    cir.setReturnValue(true);
                }
            });
        }
    }

}
