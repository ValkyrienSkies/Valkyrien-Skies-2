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
import static org.lwjgl.glfw.GLFW.GLFW_VISIBLE;
import static org.lwjgl.glfw.GLFW.glfwCreateWindow;
import static org.lwjgl.glfw.GLFW.glfwDefaultWindowHints;
import static org.lwjgl.glfw.GLFW.glfwDestroyWindow;
import static org.lwjgl.glfw.GLFW.glfwInit;
import static org.lwjgl.glfw.GLFW.glfwMakeContextCurrent;
import static org.lwjgl.glfw.GLFW.glfwTerminate;
import static org.lwjgl.glfw.GLFW.glfwWindowHint;
import static org.lwjgl.opengl.GL11.GL_NO_ERROR;
import static org.lwjgl.opengl.GL11.GL_TRUE;
import static org.lwjgl.opengl.GL11.glGetError;
import static org.lwjgl.opengl.GL11.glGetInteger;
import static org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL15.glGetBufferSubData;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER;
import static org.lwjgl.opengl.GL32.GL_CONTEXT_CORE_PROFILE_BIT;
import static org.lwjgl.opengl.GL32.GL_CONTEXT_PROFILE_MASK;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;

class ShipLayerArenaCoreProfileTest {

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void sharedIndexBufferUploadsAndBindsOnCoreProfileWithVaoZeroBound() {
        withCoreProfileContext(() -> {
            assertTrue((glGetInteger(GL_CONTEXT_PROFILE_MASK) & GL_CONTEXT_CORE_PROFILE_BIT) != 0,
                "Expected an OpenGL Core Profile context");

            ShipLayerArena.bypassGlStateManager = true;
            ShipLayerArena.deleteSharedIndexBuffer();
            final ShipLayerArena arena = new ShipLayerArena();
            final ByteBuffer quads = MemoryUtil.memCalloc(2 * QuadBucketer.BYTES_PER_QUAD);
            final IntBuffer counts = MemoryUtil.memAllocInt(1);
            final PointerBuffer offsets = MemoryUtil.memAllocPointer(1);
            final IntBuffer baseVertices = MemoryUtil.memAllocInt(1);
            try {
                glBindVertexArray(0);
                while (glGetError() != GL_NO_ERROR) {
                }

                final QuadBucketer.Result meta = new QuadBucketer.Result();
                meta.quadCount = 2;
                meta.bucketCounts[0] = 2;
                assertNotEquals(null, arena.uploadSection(null, quads, meta));
                assertEquals(GL_NO_ERROR, glGetError());

                glBindVertexArray(arena.vaoId());
                final int attachedEbo = glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING);
                assertNotEquals(0, attachedEbo);

                final ShortBuffer firstQuadIndices = BufferUtils.createShortBuffer(6);
                GL15.glBindBuffer(GL_COPY_READ_BUFFER, attachedEbo);
                glGetBufferSubData(GL_COPY_READ_BUFFER, 0L, firstQuadIndices);
                GL15.glBindBuffer(GL_COPY_READ_BUFFER, 0);

                final short[] expected = {0, 1, 2, 2, 3, 0};
                for (int i = 0; i < expected.length; i++) {
                    assertEquals(expected[i], firstQuadIndices.get(i));
                }

                counts.put(0, 2 * ShipLayerArena.INDICES_PER_QUAD);
                offsets.put(0, 0L);
                baseVertices.put(0, 0);
                arena.drawMulti(counts, offsets, baseVertices, 1);
                assertEquals(GL_NO_ERROR, glGetError());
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

    private static void withCoreProfileContext(final Runnable body) {
        assertTrue(glfwInit());
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GL_TRUE);
        final long window = glfwCreateWindow(16, 16, "Ship layer arena core profile test", 0L, 0L);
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
