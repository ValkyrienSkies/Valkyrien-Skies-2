package org.valkyrienskies.mod.mixinducks.mod_compat.sodium;

import java.util.WeakHashMap;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.Camera;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.mixinducks.client.render.NestedShipView;

public interface RenderSectionManagerDuck extends NestedShipView {

    WeakHashMap<ClientShip, SortedRenderLists> vs_getShipRenderLists();

    boolean vs$hasWorldGeometry(int x, int y, int z);

    boolean vs$isShipChunkVisible(int x, int y, int z);

    void vs$markShipRenderListsDirty();

    void vs$invalidateShipSectionCache(ClientShip ship);

    void vs$updateShipRenderLists(Camera camera, Viewport viewport, int frame, boolean spectator);

    /**
     * Render lists holding every section of one ship that has a render section, not culled against the
     * world camera. Built into view-local lists, so the frame's own lists are untouched. Null when the ship
     * has no sections. Used by ship portraits.
     */
    SortedRenderLists vs$createShipPortraitLists(ClientShip ship);
}
