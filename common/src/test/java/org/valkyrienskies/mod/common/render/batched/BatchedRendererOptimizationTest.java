package org.valkyrienskies.mod.common.render.batched;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import static org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11.GL_LINEAR;
import static org.lwjgl.opengl.GL11.GL_NO_ERROR;
import static org.lwjgl.opengl.GL11.GL_RGBA;
import static org.lwjgl.opengl.GL11.GL_RGBA8;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11.GL_TRUE;
import static org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11.glBindTexture;
import static org.lwjgl.opengl.GL11.glClear;
import static org.lwjgl.opengl.GL11.glClearColor;
import static org.lwjgl.opengl.GL11.glDeleteTextures;
import static org.lwjgl.opengl.GL11.glDisable;
import static org.lwjgl.opengl.GL11.glGenTextures;
import static org.lwjgl.opengl.GL11.glGetError;
import static org.lwjgl.opengl.GL11.glReadPixels;
import static org.lwjgl.opengl.GL11.glTexImage2D;
import static org.lwjgl.opengl.GL11.glTexParameteri;
import static org.lwjgl.opengl.GL11.glViewport;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL15.glGetBufferSubData;
import static org.lwjgl.opengl.GL20.GL_VALIDATE_STATUS;
import static org.lwjgl.opengl.GL20.glGetAttribLocation;
import static org.lwjgl.opengl.GL20.glGetProgramInfoLog;
import static org.lwjgl.opengl.GL20.glGetProgrami;
import static org.lwjgl.opengl.GL20.glGetUniformLocation;
import static org.lwjgl.opengl.GL20.glUniform1f;
import static org.lwjgl.opengl.GL20.glUniform1i;
import static org.lwjgl.opengl.GL20.glUniform3f;
import static org.lwjgl.opengl.GL20.glUniform3i;
import static org.lwjgl.opengl.GL20.glUniform4f;
import static org.lwjgl.opengl.GL20.glUniformMatrix4fv;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL20.glValidateProgram;
import static org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
import static org.lwjgl.opengl.GL30.GL_R32UI;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;
import static org.lwjgl.opengl.GL30.glBindFramebuffer;
import static org.lwjgl.opengl.GL30.glCheckFramebufferStatus;
import static org.lwjgl.opengl.GL30.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30.glFramebufferTexture2D;
import static org.lwjgl.opengl.GL30.glGenFramebuffers;
import static org.lwjgl.opengl.GL31.GL_TEXTURE_BUFFER;
import static org.lwjgl.opengl.GL31.glTexBuffer;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.common.render.light.ShipShadowMap;
import org.valkyrienskies.mod.common.render.light.ShipShadowMapLayout;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipEmitterList;

class BatchedRendererOptimizationTest {

    @Test
    void quadArenaAllocatorCoalescingAndReuse() {
        final QuadArenaAllocator alloc = new QuadArenaAllocator(64);
        assertEquals(64, alloc.capacityQuads());
        assertEquals(64, alloc.totalFreeQuads());

        final int s1 = alloc.allocate(16);
        final int s2 = alloc.allocate(32);
        final int s3 = alloc.allocate(16);
        assertEquals(0, s1);
        assertEquals(16, s2);
        assertEquals(48, s3);
        assertEquals(64, alloc.usedQuads());
        assertEquals(0, alloc.totalFreeQuads());
        assertEquals(-1, alloc.allocate(1));

        alloc.free(s2, 32);
        alloc.free(s1, 16);
        assertEquals(48, alloc.totalFreeQuads());
        final int coalesced = alloc.allocate(48);
        assertEquals(0, coalesced);
        assertEquals(64, alloc.usedQuads());

        alloc.free(s3, 16);
        alloc.free(coalesced, 48);
        assertEquals(0, alloc.usedQuads());
        assertEquals(64, alloc.totalFreeQuads());
        assertEquals(0, alloc.allocate(64));
        assertEquals(16, QuadArenaAllocator.roundedCapacity(1));
        assertEquals(16, QuadArenaAllocator.roundedCapacity(16));
        assertTrue(QuadArenaAllocator.roundedCapacity(100) >= 125);
        assertTrue(QuadArenaAllocator.canReuseInPlace(64, 10));
        assertTrue(QuadArenaAllocator.canReuseInPlace(128, 64));
        assertFalse(QuadArenaAllocator.canReuseInPlace(32, 33));
        assertFalse(QuadArenaAllocator.canReuseInPlace(256, 32));

        alloc.reset(256, 40);
        assertEquals(256, alloc.capacityQuads());
        assertEquals(40, alloc.usedQuads());
        assertEquals(216, alloc.totalFreeQuads());
        assertEquals(40, alloc.allocate(32));
    }

    @Test
    void quadBucketerClassificationNormalFixAndVisibility() {
        final int totalQuads = 8;
        final ByteBuffer buf = MemoryUtil.memAlloc(totalQuads * QuadBucketer.BYTES_PER_QUAD);
        try (QuadBucketer bucketer = new QuadBucketer()) {
            putQuad(buf, 0,
                0, 0, 0,  0, 0, 1,  0, 1, 1,  0, 1, 0,
                -1, 0, 0, 0xFFFFFFFF);
            putQuad(buf, 1,
                1, 0, 1,  1, 0, 0,  1, 1, 0,  1, 1, 1,
                1, 0, 0, 0xFFFFFFFF);
            putQuad(buf, 2,
                0, 0, 0,  1, 0, 0,  1, 0, 1,  0, 0, 1,
                0, -1, 0, 0xFFFFFFFF);
            putQuad(buf, 3,
                0, 1, 0,  0, 1, 1,  1, 1, 1,  1, 1, 0,
                0, 1, 0, 0xFFFFFFFF);
            putQuad(buf, 4,
                1, 0, 0,  0, 0, 0,  0, 1, 0,  1, 1, 0,
                0, 0, -1, 0xFFFFFFFF);
            putQuad(buf, 5,
                0, 0, 1,  1, 0, 1,  1, 1, 1,  0, 1, 1,
                0, 0, 1, 0xFFFFFFFF);
            putQuad(buf, 6,
                0, 0, 0,  1, 0, 1,  1, 1, 1,  0, 1, 0,
                0.707f, 0, -0.707f, 0xFFFFFFFF);
            putQuad(buf, 7,
                1, 0, 1,  1, 0, 0,  1, 1, 0,  1, 1, 1,
                0, 1, 0, 0xFFFFFFFF);

            buf.limit(totalQuads * QuadBucketer.BYTES_PER_QUAD);
            final QuadBucketer.Result res = new QuadBucketer.Result();
            bucketer.bucket(buf, null, null, res);

            assertEquals(8, res.quadCount);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_UNASSIGNED]);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_NEG_X]);
            assertEquals(2, res.bucketCounts[QuadBucketer.BUCKET_POS_X]);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_NEG_Y]);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_POS_Y]);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_NEG_Z]);
            assertEquals(1, res.bucketCounts[QuadBucketer.BUCKET_POS_Z]);

            assertEquals(0.0f, res.minX, 1e-5f);
            assertEquals(1.0f, res.maxX, 1e-5f);
            assertEquals(0.0f, res.negXMax, 1e-5f);
            assertEquals(1.0f, res.posXMin, 1e-5f);

            final long outAddr = MemoryUtil.memAddress(res.output);
            final int posXStartQuad = res.bucketCounts[QuadBucketer.BUCKET_UNASSIGNED]
                + res.bucketCounts[QuadBucketer.BUCKET_NEG_X];
            for (int q = posXStartQuad; q < posXStartQuad + 2; q++) {
                final long qAddr = outAddr + (long) q * QuadBucketer.BYTES_PER_QUAD;
                assertEquals(127, MemoryUtil.memGetByte(qAddr + 28));
                assertEquals(0, MemoryUtil.memGetByte(qAddr + 29));
                assertEquals(0, MemoryUtil.memGetByte(qAddr + 30));
            }

            final int maskNegX = QuadBucketer.visibleBucketMask(-5.0f, 0.5f, 0.5f, true,
                res.negXMax, res.posXMin, res.negYMax, res.posYMin, res.negZMax, res.posZMin);
            assertTrue((maskNegX & (1 << QuadBucketer.BUCKET_UNASSIGNED)) != 0);
            assertTrue((maskNegX & (1 << QuadBucketer.BUCKET_NEG_X)) != 0);
            assertFalse((maskNegX & (1 << QuadBucketer.BUCKET_POS_X)) != 0);

            final int maskPosX = QuadBucketer.visibleBucketMask(5.0f, 0.5f, 0.5f, true,
                res.negXMax, res.posXMin, res.negYMax, res.posYMin, res.negZMax, res.posZMin);
            assertTrue((maskPosX & (1 << QuadBucketer.BUCKET_POS_X)) != 0);
            assertFalse((maskPosX & (1 << QuadBucketer.BUCKET_NEG_X)) != 0);

            assertEquals(QuadBucketer.ALL_BUCKETS_MASK,
                QuadBucketer.visibleBucketMask(5.0f, 0.5f, 0.5f, false,
                    res.negXMax, res.posXMin, res.negYMax, res.posYMin, res.negZMax, res.posZMin));
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    @Test
    void blockEntityViewPreservesWorldDistanceOnScaledShips() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        final BlockPos pos = new BlockPos(-28_669_955, 128, 12_290_047);
        final Vec3 local = pos.getCenter().add(6, -8, 12);
        assertEquals(local, ShipBatchRenderer.blockEntityView(local, pos, new Vector3d(1.0)));
        final Vec3 view = ShipBatchRenderer.blockEntityView(local, pos, new Vector3d(0.5, 0.5, 1.0));
        assertEquals(13.0, view.distanceTo(pos.getCenter()), 1.0e-8);
        assertFalse(view.closerThan(pos.getCenter(), 12.0));
        assertTrue(view.closerThan(pos.getCenter(), 14.0));
    }

    @Test
    void shipSpaceFrustumCullingAndFrontToBackOrder() {
        final Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70.0), 16f / 9f, 0.05f, 256.0f);
        final Matrix4f modelView = new Matrix4f().translate(0.0f, 0.0f, -20.0f).rotateY((float) Math.toRadians(45.0));
        final Matrix4f clip = new Matrix4f(proj).mul(modelView);
        final FrustumIntersection frustum = new FrustumIntersection(clip);

        assertTrue(frustum.testAab(-1f, -1f, -1f, 1f, 1f, 1f));
        assertFalse(frustum.testAab(0f, 0f, 40f, 2f, 2f, 42f)); // behind camera
        assertFalse(frustum.testAab(90f, 0f, 90f, 92f, 2f, 92f)); // outside right frustum plane at z_view=-20

        for (final int count : new int[] { 7, 45 }) {
            final float[] distSq = new float[count];
            final int[] indices = new int[count];
            for (int i = 0; i < count; i++) {
                distSq[i] = ((count - 1 - i) * 7) % count;
                indices[i] = i;
            }
            ShipSectionSort.sortIndices(count, distSq, indices);
            for (int i = 1; i < count; i++) {
                assertTrue(distSq[indices[i - 1]] <= distSq[indices[i]]);
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void shaderPackFadeOnlyMovesForDistantShipDraws() {
        withHiddenGlContext(() -> {
            final LodCompat.ShipLodFade fade = new LodCompat.ShipLodFade();
            for (final boolean dh : new boolean[] {true, false}) {
                final int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
                final int program = GL20.glCreateProgram();
                try {
                    GL20.glShaderSource(fragment, "#version 330 core\nuniform float far;\n"
                        + (dh ? "uniform float dhNearPlane;\n" : "const float dhNearPlane = 0.0;\n")
                        + "out vec4 color; void main() { color = vec4(far, dhNearPlane, 0.0, 1.0); }");
                    GL20.glCompileShader(fragment);
                    GL20.glAttachShader(program, fragment);
                    GL20.glLinkProgram(program);
                    assertEquals(GL_TRUE, glGetProgrami(program, GL20.GL_LINK_STATUS), glGetProgramInfoLog(program));
                    glUseProgram(program);
                    final int far = glGetUniformLocation(program, "far");
                    final int near = glGetUniformLocation(program, "dhNearPlane");
                    assertTrue(far >= 0);
                    assertEquals(dh, near >= 0);
                    glUniform1f(far, 80.0f);
                    if (dh) glUniform1f(near, 32.0f);
                    fade.apply(program, 24.0f);
                    assertEquals(80.0f, GL20.glGetUniformf(program, far));
                    fade.restore();
                    fade.apply(program, 288.0f);
                    fade.apply(program, 288.0f);
                    if (dh) assertEquals(288.0f, GL20.glGetUniformf(program, near));
                    assertEquals(dh ? 336.0f : 80.0f, GL20.glGetUniformf(program, far));
                    fade.restore();
                    if (dh) assertEquals(32.0f, GL20.glGetUniformf(program, near));
                    assertEquals(80.0f, GL20.glGetUniformf(program, far));
                    assertEquals(GL_NO_ERROR, glGetError());
                } finally {
                    glUseProgram(0);
                    GL20.glDeleteProgram(program);
                    GL20.glDeleteShader(fragment);
                }
            }
        });
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void specializedShadersCompileValidateAndPreserveEarlyZ() {
        withHiddenGlContext(() -> {
            final ShipBatchedShaderCache cache = new ShipBatchedShaderCache();
            final int dummy2D = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, dummy2D);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);

            final int dummyTbo = GL15.glGenBuffers();
            glBindBuffer(GL_TEXTURE_BUFFER, dummyTbo);
            GL15.nglBufferData(GL_TEXTURE_BUFFER, 64, MemoryUtil.NULL, GL15.GL_STATIC_DRAW);
            final int dummyFloatTboTex = glGenTextures();
            glBindTexture(GL_TEXTURE_BUFFER, dummyFloatTboTex);
            glTexBuffer(GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, dummyTbo);
            final int dummyUintTboTex = glGenTextures();
            glBindTexture(GL_TEXTURE_BUFFER, dummyUintTboTex);
            glTexBuffer(GL_TEXTURE_BUFFER, GL_R32UI, dummyTbo);

            final ShipShadowMap shadowMap = new ShipShadowMap();
            final ShipShadowMapLayout layout = new ShipShadowMapLayout();
            layout.update(0.0, 0.0, 0.0, -1.0, 1.0, 2);
            shadowMap.render(BufferUtils.createByteBuffer(0), 0, layout);

            try {
                final ShipBatchedShaderCache.CompiledProgram fastSolid = cache.get(0, 0);
                assertNotNull(fastSolid);
                assertEquals(-1, fastSolid.uLodOcclusion);
                assertEquals(-1, fastSolid.uLocalToCameraRel);
                assertEquals(-1, fastSolid.uRenderOrigin);
                assertEquals(-1, fastSolid.uShipEmitterCount);
                assertEquals(-1, glGetUniformLocation(fastSolid.programId, "ShipTransforms"));
                assertEquals(-1, glGetUniformLocation(fastSolid.programId, "u_VsLightSections"));
                assertEquals(-1, glGetUniformLocation(fastSolid.programId, "u_VsShipShadowMap"));
                assertEquals(-1, glGetAttribLocation(fastSolid.programId, "Normal"));

                for (final int unit : new int[] { 0, 2, LodCompat.DEPTH_TEXTURE_UNIT }) {
                    glActiveTexture(GL_TEXTURE0 + unit);
                    glBindTexture(GL_TEXTURE_2D, dummy2D);
                }
                for (final int unit : new int[] {
                    VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT,
                    VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT
                }) {
                    glActiveTexture(GL_TEXTURE0 + unit);
                    glBindTexture(GL_TEXTURE_BUFFER, dummyUintTboTex);
                }
                glActiveTexture(GL_TEXTURE0 + VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                glBindTexture(GL_TEXTURE_BUFFER, dummyFloatTboTex);
                glActiveTexture(GL_TEXTURE0);

                final int[] masks = {
                    0,
                    ShipBatchedShaderCache.FEAT_LOD_OCCLUSION,
                    ShipBatchedShaderCache.FEAT_DYNAMIC_LIGHT,
                    ShipBatchedShaderCache.FEAT_SHIP_GLOW,
                    ShipBatchedShaderCache.FEAT_SHIP_SHADOWS,
                    ShipBatchedShaderCache.FEAT_BETTER_SHADING,
                    ShipBatchedShaderCache.FEAT_LOD_OCCLUSION
                        | ShipBatchedShaderCache.FEAT_DYNAMIC_LIGHT
                        | ShipBatchedShaderCache.FEAT_SHIP_GLOW
                        | ShipBatchedShaderCache.FEAT_SHIP_SHADOWS
                        | ShipBatchedShaderCache.FEAT_BETTER_SHADING
                };

                for (final int layer : new int[] { 0, 1, 2, 3 }) {
                    for (final int mask : masks) {
                        final ShipBatchedShaderCache.CompiledProgram prog = cache.get(layer, mask);
                        assertNotNull(prog, "layer=" + layer + " mask=" + mask);
                        glUseProgram(prog.programId);
                        if ((mask & ShipBatchedShaderCache.FEAT_SHIP_SHADOWS) != 0) {
                            shadowMap.bindCached(layout, true,
                                prog.uShipShadowMap, prog.uShipShadowCompare, prog.uShipShadowMapEnabled,
                                prog.uShipShadowOrigin, prog.uShipShadowHeight, prog.uShipShadowCascades, 0);
                        }
                        glValidateProgram(prog.programId);
                        assertEquals(GL_TRUE, glGetProgrami(prog.programId, GL_VALIDATE_STATUS),
                            "layer=" + layer + " mask=" + mask + ": " + glGetProgramInfoLog(prog.programId));
                        assertEquals(GL_NO_ERROR, glGetError());
                    }
                }
            } finally {
                glUseProgram(0);
                glActiveTexture(GL_TEXTURE0);
                cache.clear();
                shadowMap.close();
                glDeleteTextures(dummy2D);
                glDeleteTextures(dummyFloatTboTex);
                glDeleteTextures(dummyUintTboTex);
                GL15.glDeleteBuffers(dummyTbo);
            }
        });
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void shipLayerArenaPartialUpdateCompactionAndMultiDraw() {
        withHiddenGlContext(() -> {
            ShipLayerArena.bypassGlStateManager = true;
            final ShipBatchedShaderCache cache = new ShipBatchedShaderCache();
            final ShipLayerArena arena = new ShipLayerArena();

            final int tex2D = glGenTextures();
            final int fbo = glGenFramebuffers();
            final int fboColor = glGenTextures();
            final ByteBuffer q1 = MemoryUtil.memAlloc(4 * QuadBucketer.BYTES_PER_QUAD);
            final ByteBuffer q2 = MemoryUtil.memAlloc(4 * QuadBucketer.BYTES_PER_QUAD);
            final ByteBuffer q2Updated = MemoryUtil.memAlloc(4 * QuadBucketer.BYTES_PER_QUAD);
            final ByteBuffer q2Huge = MemoryUtil.memAlloc(400 * QuadBucketer.BYTES_PER_QUAD);
            final ByteBuffer q3 = MemoryUtil.memAlloc(4 * QuadBucketer.BYTES_PER_QUAD);
            ByteBuffer r1Out = null;
            ByteBuffer r2Out = null;
            ByteBuffer r3Out = null;
            ByteBuffer r2UpOut = null;
            ByteBuffer r2HugeOut = null;

            try (QuadBucketer bucketer = new QuadBucketer()) {
                final ByteBuffer white = MemoryUtil.memAlloc(4);
                white.putInt(0xFFFFFFFF).flip();
                glBindTexture(GL_TEXTURE_2D, tex2D);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, white);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                MemoryUtil.memFree(white);

                glBindTexture(GL_TEXTURE_2D, fboColor);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 16, 16, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboColor, 0);
                assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));

                fillFaceQuads(q1, 4, -0.5f, -0.5f, 0.5f, 0.5f, 0xFF0000FF); // red
                fillFaceQuads(q2, 4, -0.5f, -0.5f, 0.5f, 0.5f, 0xFF00FF00); // green
                fillFaceQuads(q2Updated, 4, -0.5f, -0.5f, 0.5f, 0.5f, 0xFFFF0000); // blue (ABGR)
                fillFaceQuads(q2Huge, 400, -0.5f, -0.5f, 0.5f, 0.5f, 0xFFFF00FF);
                fillFaceQuads(q3, 4, -0.5f, -0.5f, 0.5f, 0.5f, 0xFFFFFFFF); // white

                final QuadBucketer.Result r1 = bucketCopy(bucketer, q1);
                r1Out = r1.output;
                final QuadBucketer.Result r2 = bucketCopy(bucketer, q2);
                r2Out = r2.output;
                final QuadBucketer.Result r3 = bucketCopy(bucketer, q3);
                r3Out = r3.output;

                final ShipLayerArena.Slice s1 = arena.uploadSection(null, r1.output, r1);
                ShipLayerArena.Slice s2 = arena.uploadSection(null, r2.output, r2);
                final ShipLayerArena.Slice s3 = arena.uploadSection(null, r3.output, r3);
                final int initialVbo = arena.vboId();
                assertNotEquals(0, initialVbo);

                final byte[] expectedS1 = readSliceBytes(r1.output, r1.quadCount);
                final byte[] expectedS3 = readSliceBytes(r3.output, r3.quadCount);

                final QuadBucketer.Result r2Up = bucketCopy(bucketer, q2Updated);
                r2UpOut = r2Up.output;
                s2 = arena.uploadSection(s2, r2Up.output, r2Up);
                assertEquals(initialVbo, arena.vboId());
                assertArrayEquals(expectedS1, readGpuSlice(arena.vboId(), s1));
                assertArrayEquals(readSliceBytes(r2Up.output, r2Up.quadCount), readGpuSlice(arena.vboId(), s2));
                assertArrayEquals(expectedS3, readGpuSlice(arena.vboId(), s3));

                final QuadBucketer.Result r2Huge = bucketCopy(bucketer, q2Huge);
                r2HugeOut = r2Huge.output;
                s2 = arena.uploadSection(s2, r2Huge.output, r2Huge);
                assertArrayEquals(expectedS1, readGpuSlice(arena.vboId(), s1));
                assertArrayEquals(readSliceBytes(r2Huge.output, r2Huge.quadCount), readGpuSlice(arena.vboId(), s2));
                assertArrayEquals(expectedS3, readGpuSlice(arena.vboId(), s3));
                assertEquals(GL_NO_ERROR, glGetError());

                // Draw ONLY s1 (red) via drawMulti into the FBO (culled s2 & s3 must not draw).
                final ShipBatchedShaderCache.CompiledProgram prog = cache.get(0, 0);
                assertNotNull(prog);
                glViewport(0, 0, 16, 16);
                glDisable(GL11.GL_DEPTH_TEST);
                glDisable(GL11.GL_CULL_FACE);
                glClearColor(0f, 0f, 0f, 1f);
                glClear(GL_COLOR_BUFFER_BIT);

                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, tex2D);
                glActiveTexture(GL_TEXTURE0 + 2);
                glBindTexture(GL_TEXTURE_2D, tex2D);
                glActiveTexture(GL_TEXTURE0);

                glUseProgram(prog.programId);
                final FloatBuffer matBuf = BufferUtils.createFloatBuffer(16);
                new Matrix4f().identity().get(matBuf);
                glUniformMatrix4fv(prog.uProjMat, false, matBuf);
                glUniformMatrix4fv(prog.uModelViewMat, false, matBuf);
                glUniform3f(prog.uChunkOffset, 0f, 0f, 0f);
                glUniform4f(prog.uColorModulator, 1f, 1f, 1f, 1f);
                glUniform1f(prog.uFogStart, 100f);
                glUniform1f(prog.uFogEnd, 200f);
                glUniform4f(prog.uFogColor, 0f, 0f, 0f, 0f);
                glUniform1i(prog.uFogShape, 0);

                final IntBuffer counts = MemoryUtil.memAllocInt(1);
                final PointerBuffer offsets = MemoryUtil.memAllocPointer(1);
                final IntBuffer baseVerts = MemoryUtil.memAllocInt(1);
                try {
                    counts.put(0, s1.quadCount * ShipLayerArena.INDICES_PER_QUAD);
                    offsets.put(0, 0L);
                    baseVerts.put(0, s1.firstQuad * 4);
                    arena.drawMulti(counts, offsets, baseVerts, 1);
                } finally {
                    MemoryUtil.memFree(counts);
                    MemoryUtil.memFree(offsets);
                    MemoryUtil.memFree(baseVerts);
                }

                final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
                glReadPixels(8, 8, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
                assertEquals(255, pixel.get(0) & 255);
                assertEquals(0, pixel.get(1) & 255);
                assertEquals(0, pixel.get(2) & 255);
                assertEquals(GL_NO_ERROR, glGetError());
            } finally {
                glUseProgram(0);
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                glDeleteFramebuffers(fbo);
                glDeleteTextures(fboColor);
                glDeleteTextures(tex2D);
                arena.close();
                ShipLayerArena.deleteSharedIndexBuffer();
                cache.clear();
                MemoryUtil.memFree(q1);
                MemoryUtil.memFree(q2);
                MemoryUtil.memFree(q2Updated);
                MemoryUtil.memFree(q2Huge);
                MemoryUtil.memFree(q3);
                if (r1Out != null) MemoryUtil.memFree(r1Out);
                if (r2Out != null) MemoryUtil.memFree(r2Out);
                if (r3Out != null) MemoryUtil.memFree(r3Out);
                if (r2UpOut != null) MemoryUtil.memFree(r2UpOut);
                if (r2HugeOut != null) MemoryUtil.memFree(r2HugeOut);
                ShipLayerArena.bypassGlStateManager = false;
            }
        });
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void emitterListTripleBufferAndGlobalBounds() {
        withHiddenGlContext(() -> {
            final VsShipEmitterList list = new VsShipEmitterList();
            try {
                list.beginFrame();
                list.appendEmitter(10.5, 64.5, -20.5, 15, 0f, 0f, 0f, 1f);
                list.appendEmitter(14.5, 64.5, -20.5, 12, 0f, 0f, 0f, 1f);
                list.upload();

                assertTrue(list.intersectsGlobalBounds(new AABBd(12.0, 62.0, -22.0, 13.0, 66.0, -18.0)));
                assertFalse(list.intersectsGlobalBounds(new AABBd(200.0, 60.0, 200.0, 210.0, 70.0, 210.0)));

                list.beginFrame();
                list.appendEmitter(10.5, 64.5, -20.5, 15, 0f, 0f, 0f, 1f);
                list.appendEmitter(14.5, 64.5, -20.5, 12, 0f, 0f, 0f, 1f);
                list.upload();

                for (int step = 1; step <= 4; step++) {
                    list.beginFrame();
                    list.appendEmitter(10.5 + step, 64.5, -20.5, 15, 0f, 0f, 0f, 1f);
                    list.appendEmitter(14.5 + step, 64.5, -20.5, 12, 0f, 0f, 0f, 1f);
                    list.upload();
                }
                assertEquals(GL_NO_ERROR, glGetError());
            } finally {
                list.delete();
            }
        });
    }

    private static QuadBucketer.Result bucketCopy(final QuadBucketer bucketer, final ByteBuffer src) {
        final QuadBucketer.Result res = new QuadBucketer.Result();
        src.position(0);
        bucketer.bucket(src, null, null, res);
        final ByteBuffer copy = MemoryUtil.memAlloc(res.quadCount * QuadBucketer.BYTES_PER_QUAD);
        MemoryUtil.memCopy(MemoryUtil.memAddress(res.output), MemoryUtil.memAddress(copy),
            (long) res.quadCount * QuadBucketer.BYTES_PER_QUAD);
        res.output = copy;
        return res;
    }

    private static byte[] readSliceBytes(final ByteBuffer buf, final int quadCount) {
        final byte[] out = new byte[quadCount * QuadBucketer.BYTES_PER_QUAD];
        for (int i = 0; i < out.length; i++) {
            out[i] = buf.get(i);
        }
        return out;
    }

    private static byte[] readGpuSlice(final int vbo, final ShipLayerArena.Slice slice) {
        final int bytes = slice.quadCount * QuadBucketer.BYTES_PER_QUAD;
        final ByteBuffer read = BufferUtils.createByteBuffer(bytes);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glGetBufferSubData(GL_ARRAY_BUFFER, (long) slice.firstQuad * QuadBucketer.BYTES_PER_QUAD, read);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        final byte[] out = new byte[bytes];
        read.get(out);
        return out;
    }

    private static void fillFaceQuads(final ByteBuffer buf, final int count,
        final float minX, final float minY, final float maxX, final float maxY, final int abgrColor) {
        buf.clear();
        for (int i = 0; i < count; i++) {
            putQuad(buf, i,
                minX, minY, -0.5f,  maxX, minY, -0.5f,  maxX, maxY, -0.5f,  minX, maxY, -0.5f,
                0f, 0f, 1f, abgrColor);
        }
        buf.limit(count * QuadBucketer.BYTES_PER_QUAD);
    }

    private static void putQuad(final ByteBuffer buf, final int quadIndex,
        final float x0, final float y0, final float z0,
        final float x1, final float y1, final float z1,
        final float x2, final float y2, final float z2,
        final float x3, final float y3, final float z3,
        final float nx, final float ny, final float nz, final int abgrColor) {
        putVertex(buf, quadIndex * 4, x0, y0, z0, 0f, 0f, nx, ny, nz, abgrColor);
        putVertex(buf, quadIndex * 4 + 1, x1, y1, z1, 1f, 0f, nx, ny, nz, abgrColor);
        putVertex(buf, quadIndex * 4 + 2, x2, y2, z2, 1f, 1f, nx, ny, nz, abgrColor);
        putVertex(buf, quadIndex * 4 + 3, x3, y3, z3, 0f, 1f, nx, ny, nz, abgrColor);
    }

    private static void putVertex(final ByteBuffer buf, final int vertexIndex,
        final float x, final float y, final float z, final float u, final float v,
        final float nx, final float ny, final float nz, final int abgrColor) {
        final int base = vertexIndex * QuadBucketer.VERTEX_BYTES;
        buf.putFloat(base, x);
        buf.putFloat(base + 4, y);
        buf.putFloat(base + 8, z);
        buf.putInt(base + 12, abgrColor);
        buf.putFloat(base + 16, u);
        buf.putFloat(base + 20, v);
        buf.putShort(base + 24, (short) 240);
        buf.putShort(base + 26, (short) 240);
        buf.put(base + 28, (byte) Math.round(nx * 127.0f));
        buf.put(base + 29, (byte) Math.round(ny * 127.0f));
        buf.put(base + 30, (byte) Math.round(nz * 127.0f));
        buf.put(base + 31, (byte) 0);
    }

    private static void withHiddenGlContext(final Runnable body) {
        assertTrue(glfwInit());
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        final long window = glfwCreateWindow(16, 16, "Batched renderer test", 0L, 0L);
        assertNotEquals(0L, window);
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            while (glGetError() != GL_NO_ERROR) {
                // clear
            }
            body.run();
        } finally {
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
