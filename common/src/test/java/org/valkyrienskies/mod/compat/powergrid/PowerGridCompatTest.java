package org.valkyrienskies.mod.compat.powergrid;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import org.junit.jupiter.api.Test;

class PowerGridCompatTest {
    @Test
    void wireCaptureNeedsBothTerminals() {
        final BlockPos a = new BlockPos(-28669952, 128, 12290048);
        final BlockPos b = a.east(4);
        final CompoundTag wire = new CompoundTag();
        final CompoundTag terminal = new CompoundTag();
        terminal.putIntArray("Pos", new int[] {a.getX(), a.getY(), a.getZ()});
        wire.put("Endpoint1", terminal);
        final CompoundTag socket = new CompoundTag();
        socket.put("Position", NbtUtils.writeBlockPos(b));
        wire.put("Endpoint2", socket);
        assertFalse(PowerGridCompat.movesWith(wire, Set.of(a)));
        assertFalse(PowerGridCompat.movesWith(wire, Set.of(b)));
        assertFalse(PowerGridCompat.movesWith(wire, Set.of(a.east(2))));
        assertTrue(PowerGridCompat.movesWith(wire, Set.of(a, b)));
    }
}
