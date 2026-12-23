package org.valkyrienskies.mod.common.render.light;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.compat.flywheel.FlywheelDynLightCompat;

/** When the ship light storages are rebuilt with a Sodium renderer, whichever generation: once, before the frame's layers. */
public final class ShipLightUpdates {
    private final ShipLightUpdateScheduler scheduler = new ShipLightUpdateScheduler();

    /** On the client tick: requests a ship light update, and does the other light and biome updates. */
    public void tick(final ClientLevel level) {
        scheduler.request();
        final var profiler = Minecraft.getInstance().getProfiler();
        profiler.push("vs_dynamic_lighting");
        try {
            VsDynamicLight.populateLightSectionStorage(level);
            VsDynamicLight.populateBiomeSectionStorage(level);
            if (LoadedMods.getFlywheel() != FlywheelVersion.NONE) {
                FlywheelDynLightCompat.updateDynamicLightingForFlywheel(level);
            }
        } finally {
            profiler.pop();
        }
    }

    public void beforeRender(final ClientLevel level) {
        // Catch-up ticks must not rebuild the same light grid before a frame can use it.
        final boolean tickDue = scheduler.beginFrame(level);
        // The compute flood is cheap enough to follow the hull every frame; the CPU BFS waits for a tick.
        final boolean gpuFlood = VsDynamicLight.isGpuFloodActive();
        if (!tickDue && !gpuFlood) return;
        final var profiler = Minecraft.getInstance().getProfiler();
        profiler.push("vs_dynamic_lighting");
        try {
            VsDynamicLight.populateWorldFromShipsForFrame(level, null);
            if (gpuFlood) {
                // The flood reads world opacity over the regions the line above just measured, so the
                // light storage has to follow it, and the dispatch has to follow both.
                VsDynamicLight.populateLightSectionStorage(level);
                VsDynamicLight.dispatchGpuLightFlood();
            }
        } finally {
            profiler.pop();
        }
    }

    public void clear() {
        scheduler.clear();
    }
}
