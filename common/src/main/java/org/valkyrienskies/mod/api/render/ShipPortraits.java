package org.valkyrienskies.mod.api.render;

import net.minecraft.client.multiplayer.ClientLevel;
import org.jetbrains.annotations.ApiStatus;
import org.joml.Matrix4f;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.render.portrait.ShipPortraitRenderer;

/**
 * Off-screen rendering of one ship into the framebuffer currently bound by the caller.
 *
 * <p>Call on the render thread during level rendering. Model-view and projection are borrowed for
 * the call. The geometry is the chunk renderer's own — each ship section's buffers as the world
 * already built them — so this works whichever world backend is active.
 */
@ApiStatus.Experimental
public final class ShipPortraits {
    private ShipPortraits() {
    }

    /**
     * Draws a ship as seen from a point in its own shipyard coordinates.
     *
     * @param opaqueOnly skip the translucent layers
     * @param camX camera position in shipyard coordinates; the Sodium backend needs it to keep its
     *     world-position reconstruction exact, the vanilla backend draws from the chunk origins alone
     * @param camY as above
     * @param camZ as above
     * @return whether anything was drawn
     */
    public static boolean render(final ClientLevel level, final ClientShip ship,
        final Matrix4f modelView, final Matrix4f projection,
        final double camX, final double camY, final double camZ, final boolean opaqueOnly) {
        return ShipPortraitRenderer.render(level, ship, modelView, projection,
            camX, camY, camZ, opaqueOnly);
    }
}