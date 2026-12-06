package org.valkyrienskies.mod.common.render.batched;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR;
import static org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR;
import static org.lwjgl.glfw.GLFW.GLFW_FALSE;
import static org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE;
import static org.lwjgl.glfw.GLFW.GLFW_OPENGL_FORWARD_COMPAT;
import static org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE;
import static org.lwjgl.glfw.GLFW.GLFW_TRUE;
import static org.lwjgl.glfw.GLFW.GLFW_VISIBLE;
import static org.lwjgl.glfw.GLFW.glfwCreateWindow;
import static org.lwjgl.glfw.GLFW.glfwDefaultWindowHints;
import static org.lwjgl.glfw.GLFW.glfwDestroyWindow;
import static org.lwjgl.glfw.GLFW.glfwInit;
import static org.lwjgl.glfw.GLFW.glfwMakeContextCurrent;
import static org.lwjgl.glfw.GLFW.glfwTerminate;
import static org.lwjgl.glfw.GLFW.glfwWindowHint;
import static org.lwjgl.opengl.GL11.GL_NO_ERROR;
import static org.lwjgl.opengl.GL11.glGetError;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

class ShipLayerArenaMultiDrawTest {

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void drawMultiLeavesTheListsWritableForALongerNextList() {
        withHiddenGlContext(() -> {
            ShipLayerArena.bypassGlStateManager = true;
            final ShipLayerArena arena = new ShipLayerArena();
            final ByteBuffer quads = MemoryUtil.memCalloc(8 * QuadBucketer.BYTES_PER_QUAD);
            final IntBuffer counts = MemoryUtil.memAllocInt(16);
            final PointerBuffer offsets = MemoryUtil.memAllocPointer(16);
            final IntBuffer baseVertices = MemoryUtil.memAllocInt(16);
            try {
                final QuadBucketer.Result meta = new QuadBucketer.Result();
                meta.quadCount = 8;
                meta.bucketCounts[0] = 8;
                assertNotEquals(null, arena.uploadSection(null, quads, meta));

                fill(counts, offsets, baseVertices, 2);
                arena.drawMulti(counts, offsets, baseVertices, 2);
                assertWritable(counts, offsets, baseVertices);

                fill(counts, offsets, baseVertices, 3);
                arena.drawMulti(counts, offsets, baseVertices, 3);
                assertWritable(counts, offsets, baseVertices);
            } finally {
                MemoryUtil.memFree(quads);
                MemoryUtil.memFree(counts);
                MemoryUtil.memFree(offsets);
                MemoryUtil.memFree(baseVertices);
                arena.close();
                ShipLayerArena.deleteSharedIndexBuffer();
                ShipLayerArena.bypassGlStateManager = false;
            }
        });
    }

    private static void fill(final IntBuffer counts, final PointerBuffer offsets, final IntBuffer baseVertices,
        final int drawCount) {
        for (int i = 0; i < drawCount; i++) {
            counts.put(i, ShipLayerArena.INDICES_PER_QUAD);
            offsets.put(i, 0L);
            baseVertices.put(i, i * 4);
        }
    }

    private static void assertWritable(final IntBuffer counts, final PointerBuffer offsets,
        final IntBuffer baseVertices) {
        assertEquals(0, counts.position());
        assertEquals(counts.capacity(), counts.limit());
        assertEquals(0, offsets.position());
        assertEquals(offsets.capacity(), offsets.limit());
        assertEquals(0, baseVertices.position());
        assertEquals(baseVertices.capacity(), baseVertices.limit());
    }

    private static void withHiddenGlContext(final Runnable body) {
        assertTrue(glfwInit());
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        final long window = glfwCreateWindow(16, 16, "Ship layer arena test", 0L, 0L);
        assertNotEquals(0L, window);
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            while (glGetError() != GL_NO_ERROR) {
            }
            body.run();
        } finally {
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
