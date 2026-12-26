package org.valkyrienskies.mod.mixinducks.mod_compat.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.mixinducks.client.render.NestedShipView;

public interface SodiumWorldRendererDuck extends NestedShipView {

    @Nullable Object vs$worldGeometry(int x, int y, int z);

    default boolean vs$hasWorldGeometry(int x, int y, int z) {
        return vs$worldGeometry(x, y, z) != null;
    }

    boolean vs$isShipChunkVisible(int x, int y, int z);

    void vs$markShipRenderListsDirty();

    void vs$invalidateShipSectionCache(ClientShip ship);

    SortedRenderLists vs$getShipRenderList(ClientShip ship);
}
