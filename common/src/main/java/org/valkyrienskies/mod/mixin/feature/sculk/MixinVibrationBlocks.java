package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.particles.VibrationParticleOption;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CalibratedSculkSensorBlock;
import net.minecraft.world.level.block.SculkSensorBlock;
import net.minecraft.world.level.block.SculkShriekerBlock;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.level.gameevent.vibrations.VibrationInfo;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin({SculkSensorBlock.class, CalibratedSculkSensorBlock.class, SculkShriekerBlock.class})
public abstract class MixinVibrationBlocks {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/gameevent/vibrations/VibrationSystem$Ticker;tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/gameevent/vibrations/VibrationSystem$Data;Lnet/minecraft/world/level/gameevent/vibrations/VibrationSystem$User;)V"))
    private static void vs$tick(final Level level, final VibrationSystem.Data data, final VibrationSystem.User user,
        final Operation<Void> original) {
        if (level instanceof ServerLevel server && data.shouldReloadVibrationParticle()) {
            vs$reloadParticle(server, data, user);
        }
        original.call(level, data, user);
    }

    @Unique
    private static void vs$reloadParticle(final ServerLevel level, final VibrationSystem.Data data,
        final VibrationSystem.User user) {
        final VibrationInfo info = data.getCurrentVibration();
        if (info == null) return;
        final PositionSource destination = user.getPositionSource();
        final Vec3 pos = destination.getPosition(level).orElse(null);
        if (pos == null || !VSGameUtilsKt.isBlockInShipyard(level, pos)) return;
        final int remaining = data.getTravelTimeInTicks();
        final int total = user.calculateTravelTimeInTicks(info.distance());
        if (remaining <= 0 || total <= 0) return;
        final Vec3 target = VSGameUtilsKt.toWorldCoordinates(level, pos);
        final Vec3 source = VSGameUtilsKt.toWorldCoordinates(level, info.pos());
        final Vec3 start = target.lerp(source, Math.min(1.0, (double) remaining / total));
        if (level.sendParticles(new VibrationParticleOption(destination, remaining),
            start.x, start.y, start.z, 1, 0, 0, 0, 0) > 0) {
            data.setReloadVibrationParticle(false);
        }
    }
}
