package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.VibrationSignalParticle;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(VibrationSignalParticle.class)
public abstract class MixinVibrationSignalParticle {
    @WrapOperation(method = {"<init>", "tick"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/gameevent/PositionSource;getPosition(Lnet/minecraft/world/level/Level;)Ljava/util/Optional;"))
    private Optional<Vec3> vs$renderTarget(final PositionSource source, final Level level,
        final Operation<Optional<Vec3>> original) {
        return original.call(source, level).map(pos -> VSGameUtilsKt.toWorldRenderCoordinates((ClientLevel) level, pos));
    }
}
