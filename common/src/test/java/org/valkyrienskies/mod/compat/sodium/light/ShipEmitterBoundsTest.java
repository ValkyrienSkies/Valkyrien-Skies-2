package org.valkyrienskies.mod.compat.sodium.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class ShipEmitterBoundsTest {
    private static final int BYTES = ShipEmitterBounds.HEADER_OFFSET + ShipEmitterBounds.MASKED_HEADER_BYTES;

    private final ShipEmitterGrid grid = new ShipEmitterGrid();

    @Test
    void allRenderedLightsSurviveAtTheEdgesOfTheirRange() {
        final ByteBuffer data = MemoryUtil.memCalloc(BYTES);
        try {
            for (final float origin : new float[] {0.5f, -325.25f, 28_000_000f}) {
                for (int i = 0; i < 130; i++) {
                    data.putFloat(i * 32, origin + 8 * (i % 11));
                    data.putFloat(i * 32 + 4, 90);
                    data.putFloat(i * 32 + 8, 7 * (i / 11));
                    data.putFloat(i * 32 + 12, 8 + i % 8);
                    data.putFloat(i * 32 + 28, 1);
                }
                final int bytes = ShipEmitterBounds.writeWithMasks(MemoryUtil.memAddress(data), 130, grid);
                assertEquals(ShipEmitterBounds.MASKED_HEADER_BYTES, bytes);
                assertEquals(128f, data.getFloat(ShipEmitterBounds.GLOBAL_OFFSET + 28));
                for (int i = 0; i < 128; i++) {
                    final float radius = data.getFloat(i * 32 + 12);
                    for (int axis = 0; axis < 3; axis++) {
                        final int offset = ShipEmitterBounds.GLOBAL_OFFSET + axis * 4;
                        final float lower = data.getFloat(offset);
                        final float upper = data.getFloat(offset + 16);
                        final float center = data.getFloat(i * 32 + axis * 4);
                        for (int step = -16; step <= 16; step++) {
                            final float pos = center + radius * step / 16;
                            final int bin = Math.min(15, (int) ((pos - lower) * 16 / (upper - lower)));
                            final int index = ShipEmitterBounds.GLOBAL_OFFSET + 32 + (axis * 16 + bin) * 32;
                            final int mask = (int) data.getFloat(index + (i / 16) * 4);
                            assertTrue((mask & (1 << (i % 16))) != 0);
                        }
                    }
                }
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    @Test
    void compactCeilingsPreserveTheStrongestLightAcrossMovementAndChanges() {
        final ByteBuffer data = MemoryUtil.memCalloc(BYTES);
        try {
            for (int frame = 0; frame < 6; frame++) {
                final float origin = frame == 5 ? 28_000_000 : frame * 3.25f;
                for (int i = 0; i < 100; i++) {
                    data.putFloat(i * 32, origin + i % 10);
                    data.putFloat(i * 32 + 4, 75);
                    data.putFloat(i * 32 + 8, i / 10);
                    data.putFloat(i * 32 + 12, frame < 2 || i % 3 == 0 ? 15 : 9);
                    data.putFloat(i * 32 + 28, 1);
                }
                if (frame == 3) data.putFloat(32 + 8, 4.25f);
                if (frame == 4) {
                    data.putFloat(32 + 20, 1);
                    data.putFloat(32 + 28, 0);
                } else {
                    data.putFloat(32 + 20, 0);
                }
                ShipEmitterBounds.writeWithMasks(MemoryUtil.memAddress(data), 100, grid);
                final float mode = data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET);
                assertEquals(frame == 4 ? ShipEmitterGrid.WORLD : ShipEmitterGrid.LOCAL, mode);
                int candidates = 0;
                for (int z = 0; z <= 36; z++) {
                    for (int x = 0; x <= 36; x++) {
                        candidates += verifyCell(data, origin + x * 0.25f, 70, z * 0.25f, mode == ShipEmitterGrid.LOCAL);
                    }
                }
                assertTrue(candidates < 37 * 37 * 60);
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static int verifyCell(final ByteBuffer data, final float x, final float y, final float z,
        final boolean checkManhattan) {
        final int start = ShipEmitterBounds.GLOBAL_OFFSET + 32;
        final int ix = (int) ((x - data.getFloat(0) - data.getFloat(start)) * data.getFloat(start + 16));
        final int iy = (int) ((y - data.getFloat(4) - data.getFloat(start + 4)) * data.getFloat(start + 20));
        final int iz = (int) ((z - data.getFloat(8) - data.getFloat(start + 8)) * data.getFloat(start + 24));
        final int mask = start + 32 + (ix + 4 * (iy + 2 * iz)) * 32;
        int candidates = 0;
        double full = 0, masked = 0, fullManhattan = 0, maskedManhattan = 0;
        for (int i = 0; i < 100; i++) {
            final double dx = Math.abs(x - data.getFloat(i * 32));
            final double dy = Math.abs(y - data.getFloat(i * 32 + 4));
            final double dz = Math.abs(z - data.getFloat(i * 32 + 8));
            final float level = data.getFloat(i * 32 + 12);
            final double smooth = level - Math.sqrt(dx * dx + dy * dy + dz * dz);
            final double manhattan = level - (dx + dy + dz);
            full = Math.max(full, smooth);
            fullManhattan = Math.max(fullManhattan, manhattan);
            if (((int) data.getFloat(mask + i / 16 * 4) & (1 << (i & 15))) != 0) {
                candidates++;
                masked = Math.max(masked, smooth);
                maskedManhattan = Math.max(maskedManhattan, manhattan);
            }
        }
        assertEquals(full, masked);
        if (checkManhattan) assertEquals(fullManhattan, maskedManhattan);
        return candidates;
    }

    @Test
    void denseOrInvalidFramesDoNotReuseThePreviousMasks() {
        final ByteBuffer data = MemoryUtil.memCalloc(BYTES);
        try {
            for (int i = 0; i < 49; i++) {
                data.putFloat(i * 32, 8 * (i % 7));
                data.putFloat(i * 32 + 8, 8 * (i / 7));
                data.putFloat(i * 32 + 12, 15);
                data.putFloat(i * 32 + 28, 1);
            }
            final long ptr = MemoryUtil.memAddress(data);
            assertEquals(ShipEmitterBounds.MASKED_HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49, grid));
            assertEquals(1f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            data.putFloat(28, Float.NaN);
            assertEquals(ShipEmitterBounds.HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49, grid));
            assertEquals(0f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            data.putFloat(28, 1);
            assertEquals(ShipEmitterBounds.MASKED_HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49, grid));
            for (int i = 0; i < 49; i++) {
                data.putFloat(i * 32, i % 7);
                data.putFloat(i * 32 + 8, i / 7);
            }
            assertEquals(ShipEmitterBounds.HEADER_BYTES + ShipEmitterGrid.BYTES,
                ShipEmitterBounds.writeWithMasks(ptr, 49, grid));
            assertEquals(ShipEmitterGrid.LOCAL, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            assertEquals(ShipEmitterBounds.HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 0, grid));
            assertEquals(0f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
        } finally {
            MemoryUtil.memFree(data);
        }
    }
}
