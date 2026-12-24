package org.valkyrienskies.mod.compat.sodium.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class ShipEmitterBoundsTest {
    private static final int BYTES = ShipEmitterBounds.HEADER_OFFSET + ShipEmitterBounds.MASKED_HEADER_BYTES;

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
                final int bytes = ShipEmitterBounds.writeWithMasks(MemoryUtil.memAddress(data), 130);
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
            assertEquals(ShipEmitterBounds.MASKED_HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49));
            assertEquals(1f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            data.putFloat(28, Float.NaN);
            assertEquals(ShipEmitterBounds.HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49));
            assertEquals(0f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            data.putFloat(28, 1);
            assertEquals(ShipEmitterBounds.MASKED_HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49));
            for (int i = 0; i < 49; i++) {
                data.putFloat(i * 32, i % 7);
                data.putFloat(i * 32 + 8, i / 7);
            }
            assertEquals(ShipEmitterBounds.HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 49));
            assertEquals(0f, data.getFloat(ShipEmitterBounds.MASK_FLAG_OFFSET));
            assertEquals(ShipEmitterBounds.HEADER_BYTES, ShipEmitterBounds.writeWithMasks(ptr, 0));
        } finally {
            MemoryUtil.memFree(data);
        }
    }
}
