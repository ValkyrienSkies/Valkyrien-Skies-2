package org.valkyrienskies.mod.mixin.mod_compat.weather2;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import weather2.PerlinNoiseHelper;
import weather2.weathersystem.WeatherManager;
import weather2.weathersystem.wind.WindManager;

@Pseudo
@Mixin(value = WindManager.class, remap = false)
public abstract class MixinWindManager {
    @Shadow public WeatherManager manager;

    @Inject(method = "getWindSpeedPerlinNoise", at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$sampleServerWind(final Vec3 pos, final CallbackInfoReturnable<Float> cir) {
        if (!(manager.getWorld() instanceof ServerLevel level)) return;
        final double time = level.getGameTime() * 2.0;
        final double sample = PerlinNoiseHelper.get().getPerlinNoise().getValue(
            Math.floor(pos.x) * 10.0 + time, Math.floor(pos.z) * 10.0 + time, 0.0);
        cir.setReturnValue((float) Mth.clamp(sample * 4.0, -1.5, 1.5));
    }
}
