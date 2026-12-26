package org.valkyrienskies.mod.mixinducks.mod_compat.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.mixinducks.client.render.NestedShipView;

public interface SodiumWorldRendererDuck extends NestedShipView {

    boolean vs$hasWorldGeometry(int x, int y, int z);

    boolean vs$isShipChunkVisible(int x, int y, int z);

    void vs$markShipRenderListsDirty();

    void vs$invalidateShipSectionCache(ClientShip ship);

    SortedRenderLists vs$getShipRenderList(ClientShip ship);

    /** The world's section manager, so a ship portrait can reach the ship sections outside the chunk pass. */
    RenderSectionManager vs$getRenderSectionManager();
}
