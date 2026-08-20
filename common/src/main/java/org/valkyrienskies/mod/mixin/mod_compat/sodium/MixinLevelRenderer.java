package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import me.jellysquid.mods.sodium.client.world.WorldRendererExtended;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.compat.flywheel.FlywheelDynLightCompat;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;
import org.valkyrienskies.mod.mixinducks.client.render.NestedShipView;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.SodiumWorldRendererDuck;
import org.valkyrienskies.mod.common.render.light.ShipLightUpdateScheduler;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;

@Mixin(LevelRenderer.class)
public class MixinLevelRenderer implements NestedShipView {
    @Shadow
    private @Nullable ClientLevel level;

    @Override
    public void vs$renderNestedShipView(final Runnable draw) {
        final var renderer = ((WorldRendererExtended) this).sodium$getWorldRenderer();
        if (renderer instanceof SodiumWorldRendererDuck duck) duck.vs$renderNestedShipView(draw);
        else draw.run();
    }

    @Unique
    private final ShipLightUpdateScheduler vs$shipLightUpdates = new ShipLightUpdateScheduler();

    /** Request a ship light update. Keep the other light and biome updates on the client tick. */
    @Inject(
        method = "tick",
        at = @At("HEAD")
    )
    private void updateDynamicLight(CallbackInfo ci) {
        vs$shipLightUpdates.request();
        Minecraft.getInstance().getProfiler().push("vs_dynamic_lighting");
        try {
            SodiumCompat.populateLightSectionStorage(level);
            SodiumCompat.populateBiomeSectionStorage(level);
            if (LoadedMods.getFlywheel() != FlywheelVersion.NONE) {
                FlywheelDynLightCompat.updateDynamicLightingForFlywheel(level);
            }
        } finally {
            Minecraft.getInstance().getProfiler().pop();
        }
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void vs$updateShipLightBeforeRender(final CallbackInfo ci) {
        // Catch-up ticks must not rebuild the same light grid before a frame can use it.
        final boolean tickDue = vs$shipLightUpdates.beginFrame(level);
        // The compute flood is cheap enough to follow the hull every frame; the CPU BFS waits for a tick.
        final boolean gpuFlood = VsDynamicLight.isGpuFloodActive();
        if (!tickDue && !gpuFlood) return;
        Minecraft.getInstance().getProfiler().push("vs_dynamic_lighting");
        try {
            SodiumCompat.populateWorldFromShipsForFrame(level);
            if (gpuFlood) {
                // The flood reads world opacity over the regions the line above just measured, so the
                // light storage has to follow it, and the dispatch has to follow both.
                SodiumCompat.populateLightSectionStorage(level);
                SodiumCompat.dispatchGpuLightFlood();
            }
        } finally {
            Minecraft.getInstance().getProfiler().pop();
        }
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void vs$clearPendingShipLight(final CallbackInfo ci) {
        vs$shipLightUpdates.clear();
    }
}
