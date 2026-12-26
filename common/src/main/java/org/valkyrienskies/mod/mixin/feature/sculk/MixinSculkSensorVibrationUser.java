package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(targets = "net.minecraft.world.level.block.entity.SculkSensorBlockEntity$VibrationUser")
public abstract class MixinSculkSensorVibrationUser {
    @Shadow @Final protected BlockPos blockPos;

    @ModifyArg(method = "onReceiveVibration", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/gameevent/vibrations/VibrationSystem;getRedstoneStrengthForDistance(FI)I"),
        index = 0)
    private float vs$signalDistance(final float distance, @Local(argsOnly = true) final ServerLevel level,
        @Local(argsOnly = true) final BlockPos source) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, blockPos);
        if (ship == null) return distance;
        final Vec3 receiver = VSGameUtilsKt.toWorldCoordinates(ship, Vec3.atCenterOf(blockPos));
        return VibrationSystem.Listener.distanceBetweenInBlocks(source, BlockPos.containing(receiver));
    }
}
