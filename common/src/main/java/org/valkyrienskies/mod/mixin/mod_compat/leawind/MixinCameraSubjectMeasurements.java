package org.valkyrienskies.mod.mixin.mod_compat.leawind;

import java.util.function.Function;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "io.github.leawind.thirdperson.internal.bridge.camera.MinecraftCameraSubjectMeasurements", remap = false)
public abstract class MixinCameraSubjectMeasurements {
    @ModifyArg(method = "measure", at = @At(value = "INVOKE",
        target = "Ljava/util/stream/Stream;map(Ljava/util/function/Function;)Ljava/util/stream/Stream;"),
        require = 0)
    private static Function<Entity, AABB> vs$measureInWorld(final Function<Entity, AABB> resolver) {
        return entity -> {
            final AABB bounds = resolver.apply(entity);
            return entity.level() instanceof ClientLevel level
                ? VSGameUtilsKt.transformRenderAABBToWorld(level, bounds) : bounds;
        };
    }
}
