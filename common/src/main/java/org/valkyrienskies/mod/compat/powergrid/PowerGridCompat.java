package org.valkyrienskies.mod.compat.powergrid;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.Level;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

public final class PowerGridCompat {
    private PowerGridCompat() {
    }

    public static boolean movesWith(final CompoundTag wire, final Set<BlockPos> blocks) {
        return attached(wire.getCompound("Endpoint1"), blocks) && attached(wire.getCompound("Endpoint2"), blocks);
    }

    private static boolean attached(final CompoundTag endpoint, final Set<BlockPos> blocks) {
        final int[] pos = endpoint.getIntArray("Pos");
        if (pos.length == 3) return blocks.contains(new BlockPos(pos[0], pos[1], pos[2]));
        if (endpoint.contains("Position")) return blocks.contains(NbtUtils.readBlockPos(endpoint.getCompound("Position")));
        return endpoint.contains("Endpoint1") && endpoint.contains("Endpoint2") && movesWith(endpoint, blocks);
    }

    public static boolean canConnect(final Level level, final BlockPos a, final BlockPos b) {
        final boolean first = VSGameUtilsKt.isBlockInShipyard(level, a);
        if (first != VSGameUtilsKt.isBlockInShipyard(level, b)) return false;
        if (!first) return true;
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, a);
        return ship != null && ship == VSGameUtilsKt.getShipManagingPos(level, b);
    }
}
