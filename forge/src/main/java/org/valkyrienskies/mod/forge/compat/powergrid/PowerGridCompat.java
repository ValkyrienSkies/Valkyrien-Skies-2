package org.valkyrienskies.mod.forge.compat.powergrid;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

public final class PowerGridCompat {
    private PowerGridCompat() {
    }

    public static boolean canConnect(final Level level, final BlockPos a, final BlockPos b) {
        final boolean first = VSGameUtilsKt.isBlockInShipyard(level, a);
        if (first != VSGameUtilsKt.isBlockInShipyard(level, b)) return false;
        if (!first) return true;
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, a);
        return ship != null && ship == VSGameUtilsKt.getShipManagingPos(level, b);
    }
}
