package org.valkyrienskies.mod.compat.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR;
import static org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR;
import static org.lwjgl.glfw.GLFW.GLFW_FALSE;
import static org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE;
import static org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE;
import static org.lwjgl.glfw.GLFW.GLFW_VISIBLE;
import static org.lwjgl.glfw.GLFW.glfwCreateWindow;
import static org.lwjgl.glfw.GLFW.glfwDefaultWindowHints;
import static org.lwjgl.glfw.GLFW.glfwDestroyWindow;
import static org.lwjgl.glfw.GLFW.glfwInit;
import static org.lwjgl.glfw.GLFW.glfwMakeContextCurrent;
import static org.lwjgl.glfw.GLFW.glfwTerminate;
import static org.lwjgl.glfw.GLFW.glfwWindowHint;
import static org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11.GL_FLOAT;
import static org.lwjgl.opengl.GL11.GL_NEAREST;
import static org.lwjgl.opengl.GL11.GL_NO_ERROR;
import static org.lwjgl.opengl.GL11.GL_RED;
import static org.lwjgl.opengl.GL11.GL_RGBA;
import static org.lwjgl.opengl.GL11.GL_RGBA8;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.opengl.GL11.GL_TRUE;
import static org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11.glBindTexture;
import static org.lwjgl.opengl.GL11.glClear;
import static org.lwjgl.opengl.GL11.glClearColor;
import static org.lwjgl.opengl.GL11.glDeleteTextures;
import static org.lwjgl.opengl.GL11.glDisable;
import static org.lwjgl.opengl.GL11.glDrawArrays;
import static org.lwjgl.opengl.GL11.glGenTextures;
import static org.lwjgl.opengl.GL11.glGetError;
import static org.lwjgl.opengl.GL11.glReadPixels;
import static org.lwjgl.opengl.GL11.glTexImage2D;
import static org.lwjgl.opengl.GL11.glTexParameteri;
import static org.lwjgl.opengl.GL11.glViewport;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.GL_STATIC_DRAW;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL15.glBufferData;
import static org.lwjgl.opengl.GL15.glDeleteBuffers;
import static org.lwjgl.opengl.GL15.glGenBuffers;
import static org.lwjgl.opengl.GL20.GL_LINK_STATUS;
import static org.lwjgl.opengl.GL20.GL_VALIDATE_STATUS;
import static org.lwjgl.opengl.GL20.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glGetAttribLocation;
import static org.lwjgl.opengl.GL20.glGetProgramInfoLog;
import static org.lwjgl.opengl.GL20.glGetProgrami;
import static org.lwjgl.opengl.GL20.glGetUniformLocation;
import static org.lwjgl.opengl.GL20.glUniform1f;
import static org.lwjgl.opengl.GL20.glUniform1i;
import static org.lwjgl.opengl.GL20.glUniform2f;
import static org.lwjgl.opengl.GL20.glUniform3f;
import static org.lwjgl.opengl.GL20.glUniform4f;
import static org.lwjgl.opengl.GL20.glUniformMatrix3fv;
import static org.lwjgl.opengl.GL20.glUniformMatrix4fv;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL20.glValidateProgram;
import static org.lwjgl.opengl.GL20.glVertexAttrib4f;
import static org.lwjgl.opengl.GL20.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
import static org.lwjgl.opengl.GL30.GL_R32F;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;
import static org.lwjgl.opengl.GL30.glBindFramebuffer;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glCheckFramebufferStatus;
import static org.lwjgl.opengl.GL30.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30.glFramebufferTexture2D;
import static org.lwjgl.opengl.GL30.glGenFramebuffers;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;
import static org.lwjgl.opengl.GL30.glVertexAttribI2i;
import static org.lwjgl.opengl.GL31.GL_TEXTURE_BUFFER;
import static org.lwjgl.opengl.GL31.glTexBuffer;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.common.fluid.FluidOcclusionTextureState;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.light.ShipShadowMap;
import org.valkyrienskies.mod.common.render.light.ShipShadowMapLayout;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;

class VanillaLodShaderTest {

    private static final Pattern MOJ_IMPORT = Pattern.compile("(?m)^#moj_import <([^>]+)>\\s*$");
    private static final Pattern VERSION_LINE = Pattern.compile("(?m)^#version[^\\n]*$");

    private static final String[] SHIP_LAYERS = {
        "rendertype_ship_solid",
        "rendertype_ship_cutout",
        "rendertype_ship_cutout_mipped",
        "rendertype_ship_translucent"
    };

    private static final String[] WORLD_LAYERS = {
        "rendertype_solid",
        "rendertype_cutout",
        "rendertype_cutout_mipped",
        "rendertype_translucent"
    };

    @Test
    void vanillaShipShadersIncludeLodOcclusionAndWorldShadersRemainUntouched() throws IOException {
        for (final String name : SHIP_LAYERS) {
            final String json = readShader("core/" + name + ".json");
            assertTrue(json.contains("\"fragment\": \"" + name + "\""),
                name + ".json must reference dedicated fragment shader " + name);

            final String vertex = readShader("core/" + name + ".vsh");
            assertTrue(vertex.contains("v_VsViewPos"), name + ".vsh must output v_VsViewPos");
            assertTrue(vertex.contains("vs_DisableShipShade"), name + ".vsh must declare vs_DisableShipShade");

            final String expandedFragment = expandImports(readShader("core/" + name + ".fsh"));
            assertTrue(expandedFragment.contains("vs_behindLodTerrain(v_VsViewPos)"),
                name + ".fsh must call vs_behindLodTerrain(v_VsViewPos)");
        }

        final String materialFragment = expandImports(readShader("core/rendertype_ship_material.fsh"));
        assertTrue(materialFragment.contains("vs_behindLodTerrain(v_VsViewPos)"),
            "rendertype_ship_material.fsh must call vs_behindLodTerrain(v_VsViewPos)");

        for (final String name : WORLD_LAYERS) {
            final String rawFragment = readShader("core/" + name + ".fsh");
            assertFalse(rawFragment.contains("VS_SHIP_LOD_OCCLUSION"),
                name + ".fsh must not define VS_SHIP_LOD_OCCLUSION");
            if (!"rendertype_translucent".equals(name)) {
                final String expandedFragment = expandImports(rawFragment);
                assertFalse(expandedFragment.contains("vs_behindLodTerrain"),
                    name + ".fsh must not invoke vs_behindLodTerrain");
                assertFalse(expandedFragment.contains("u_VsLodOcclusion"),
                    name + ".fsh must not declare u_VsLodOcclusion");
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void vanillaShipShadersCompileValidateAndDiscardBehindLodDepth() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        assertTrue(glfwInit());
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        final long window = glfwCreateWindow(16, 16, "Vanilla LOD shader test", 0L, 0L);
        assertNotEquals(0L, window);
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            if (!RenderSystem.isOnRenderThread()) {
                RenderSystem.initRenderThread();
            }
            while (glGetError() != GL_NO_ERROR) {
                // clear
            }

            final PackResources pack = (PackResources) Proxy.newProxyInstance(
                VanillaLodShaderTest.class.getClassLoader(),
                new Class<?>[] { PackResources.class },
                (proxy, method, args) -> "packId".equals(method.getName()) ? "test" : null);
            final ResourceProvider provider = id -> {
                final String path = "/assets/" + id.getNamespace() + "/" + id.getPath();
                if (VanillaLodShaderTest.class.getResource(path) == null) {
                    return Optional.empty();
                }
                return Optional.of(new Resource(pack, () -> {
                    final InputStream stream = VanillaLodShaderTest.class.getResourceAsStream(path);
                    if (stream == null) {
                        throw new IOException("Missing resource " + path);
                    }
                    return stream;
                }));
            };

            final int vao = glGenVertexArrays();
            final int white2D = glGenTextures();
            final int lodDepthTex = glGenTextures();
            final int dummyTbo = glGenBuffers();
            final int dummyFloatTboTex = glGenTextures();
            final int fbo = glGenFramebuffers();
            final int fboColor = glGenTextures();
            final int vbo = glGenBuffers();
            final ShipShadowMap shadowMap = new ShipShadowMap();
            final ShipShadowMapLayout layout = new ShipShadowMapLayout();
            layout.update(0.0, 0.0, 0.0, -1.0, 1.0, 2);
            shadowMap.render(BufferUtils.createByteBuffer(0), 0, layout);

            try {
                glBindVertexArray(vao);

                final ByteBuffer white = MemoryUtil.memAlloc(4);
                white.putInt(0xFFFFFFFF).flip();
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, white2D);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, white);
                MemoryUtil.memFree(white);

                glActiveTexture(GL_TEXTURE0 + 2);
                glBindTexture(GL_TEXTURE_2D, white2D);
                glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.MASK_UNIT);
                glBindTexture(GL_TEXTURE_2D, white2D);

                final FloatBuffer depthData = BufferUtils.createFloatBuffer(1);
                depthData.put(0.75f).flip();
                glActiveTexture(GL_TEXTURE0 + LodCompat.DEPTH_TEXTURE_UNIT);
                glBindTexture(GL_TEXTURE_2D, lodDepthTex);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_R32F, 1, 1, 0, GL_RED, GL_FLOAT, depthData);

                glBindBuffer(GL_TEXTURE_BUFFER, dummyTbo);
                GL15.nglBufferData(GL_TEXTURE_BUFFER, 64, MemoryUtil.NULL, GL_STATIC_DRAW);
                for (final int unit : new int[] {
                    FluidOcclusionTextureState.DESCRIPTOR_UNIT,
                    VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT,
                    NativeShipPieces.PLANE_UNIT
                }) {
                    glActiveTexture(GL_TEXTURE0 + unit);
                    glBindTexture(GL_TEXTURE_BUFFER, dummyFloatTboTex);
                    glTexBuffer(GL_TEXTURE_BUFFER, GL_RGBA32F, dummyTbo);
                }
                glActiveTexture(GL_TEXTURE0);

                final String[] allShipShaders = {
                    "rendertype_ship_solid",
                    "rendertype_ship_cutout",
                    "rendertype_ship_cutout_mipped",
                    "rendertype_ship_translucent",
                    "rendertype_ship_material"
                };

                for (final String shaderName : allShipShaders) {
                    try (ShaderInstance shader = new ShaderInstance(provider, shaderName, DefaultVertexFormat.BLOCK)) {
                        final int program = shader.getId();
                        assertEquals(GL_TRUE, glGetProgrami(program, GL_LINK_STATUS), glGetProgramInfoLog(program));
                        glUseProgram(program);

                        final LodCompat.ShipShaderUniforms lodUniforms = LodCompat.ShipShaderUniforms.lookup(program);
                        assertTrue(lodUniforms.isSupported(), shaderName + " must expose active LOD uniforms");
                        assertTrue(glGetUniformLocation(program, "vs_DisableShipShade") >= 0,
                            shaderName + " must expose vs_DisableShipShade");

                        glUniform1i(glGetUniformLocation(program, "Sampler0"), 0);
                        glUniform1i(glGetUniformLocation(program, "Sampler2"), 2);
                        glUniform1i(glGetUniformLocation(program, "u_VsLodDepth"), LodCompat.DEPTH_TEXTURE_UNIT);
                        glUniform1i(glGetUniformLocation(program, "u_VsShipEmitters"),
                            VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                        glUniform1i(glGetUniformLocation(program, "VsFluidOverflowMasks"),
                            FluidOcclusionTextureState.MASK_UNIT);
                        glUniform1i(glGetUniformLocation(program, "VsFluidOverflowDescriptors"),
                            FluidOcclusionTextureState.DESCRIPTOR_UNIT);
                        glUniform1i(glGetUniformLocation(program, "vs_PiecePlanes"), NativeShipPieces.PLANE_UNIT);
                        shadowMap.bind(program, layout, false);

                        glValidateProgram(program);
                        assertEquals(GL_TRUE, glGetProgrami(program, GL_VALIDATE_STATUS),
                            shaderName + ": " + glGetProgramInfoLog(program));
                        assertEquals(GL_NO_ERROR, glGetError());
                    }
                }

                // Verify world terrain shaders do not get LOD occlusion uniforms.
                for (final String worldShaderName : WORLD_LAYERS) {
                    try (ShaderInstance worldShader = new ShaderInstance(provider, worldShaderName, DefaultVertexFormat.BLOCK)) {
                        assertEquals(-1, glGetUniformLocation(worldShader.getId(), "u_VsLodOcclusion"),
                            worldShaderName + " must not declare u_VsLodOcclusion");
                    }
                }

                glBindTexture(GL_TEXTURE_2D, fboColor);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, white2D);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboColor, 0);
                assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
                glViewport(0, 0, 1, 1);
                glDisable(GL11.GL_DEPTH_TEST);
                glDisable(GL11.GL_CULL_FACE);

                try (ShaderInstance solid = new ShaderInstance(provider, "rendertype_ship_solid", DefaultVertexFormat.BLOCK)) {
                    final int program = solid.getId();
                    glUseProgram(program);

                    final FloatBuffer projBuf = BufferUtils.createFloatBuffer(16);
                    new Matrix4f().ortho(-1f, 1f, -1f, 1f, 1f, 100f).get(projBuf);
                    final FloatBuffer mvBuf = BufferUtils.createFloatBuffer(16);
                    new Matrix4f().identity().get(mvBuf);
                    final FloatBuffer ivBuf = BufferUtils.createFloatBuffer(9);
                    new Matrix3f().identity().get(ivBuf);

                    glUniformMatrix4fv(glGetUniformLocation(program, "ProjMat"), false, projBuf);
                    glUniformMatrix4fv(glGetUniformLocation(program, "ModelViewMat"), false, mvBuf);
                    glUniformMatrix3fv(glGetUniformLocation(program, "IViewRotMat"), false, ivBuf);
                    glUniform3f(glGetUniformLocation(program, "ChunkOffset"), 0f, 0f, 0f);
                    glUniform4f(glGetUniformLocation(program, "ColorModulator"), 1f, 1f, 1f, 1f);
                    glUniform1f(glGetUniformLocation(program, "FogStart"), 1000f);
                    glUniform1f(glGetUniformLocation(program, "FogEnd"), 2000f);
                    glUniform4f(glGetUniformLocation(program, "FogColor"), 0f, 0f, 0f, 1f);
                    glUniform1i(glGetUniformLocation(program, "FogShape"), 0);
                    glUniform1i(glGetUniformLocation(program, "vs_DisableShipShade"), 1);
                    glUniform1i(glGetUniformLocation(program, "Sampler0"), 0);
                    glUniform1i(glGetUniformLocation(program, "Sampler2"), 2);
                    shadowMap.bind(program, layout, false);
                    glUniform1i(glGetUniformLocation(program, "u_VsShipGlowEnabled"), 0);
                    glUniform3f(glGetUniformLocation(program, "u_VsShipLightCameraPos"), 0f, 0f, 0f);

                    glUniform1i(glGetUniformLocation(program, "u_VsLodDepth"), LodCompat.DEPTH_TEXTURE_UNIT);
                    glUniform2f(glGetUniformLocation(program, "u_VsLodViewport"), 1f, 1f);
                    glUniform4f(glGetUniformLocation(program, "u_VsLodDepthParams"), -1.0f, -20.0f, 2.0f, -1.0f);
                    glUniform1f(glGetUniformLocation(program, "u_VsLodEmptyDepth"), 1.0f);

                    glVertexAttrib4f(glGetAttribLocation(program, "Color"), 1f, 1f, 1f, 1f);
                    final int uv0Loc = glGetAttribLocation(program, "UV0");
                    if (uv0Loc >= 0) {
                        glVertexAttrib4f(uv0Loc, 0.5f, 0.5f, 0f, 1f);
                    }
                    final int uv2Loc = glGetAttribLocation(program, "UV2");
                    if (uv2Loc >= 0) {
                        glVertexAttribI2i(uv2Loc, 240, 240);
                    }
                    final int normalLoc = glGetAttribLocation(program, "Normal");
                    if (normalLoc >= 0) {
                        glVertexAttrib4f(normalLoc, 0f, 0f, 1f, 0f);
                    }

                    final int posLoc = glGetAttribLocation(program, "Position");
                    glBindBuffer(GL_ARRAY_BUFFER, vbo);
                    glEnableVertexAttribArray(posLoc);
                    glVertexAttribPointer(posLoc, 3, GL_FLOAT, false, 0, 0L);

                    final FloatBuffer triBuf = BufferUtils.createFloatBuffer(9);
                    triBuf.put(new float[] { -1f, -1f, -50f, 3f, -1f, -50f, -1f, 3f, -50f }).flip();
                    glBufferData(GL_ARRAY_BUFFER, triBuf, GL_STATIC_DRAW);
                    glUniform1i(glGetUniformLocation(program, "u_VsLodOcclusion"), 1);
                    glClearColor(0f, 0f, 1f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                    assertPixel(0, 0, 255);

                    glUniform1i(glGetUniformLocation(program, "u_VsLodOcclusion"), 0);
                    glClearColor(0f, 0f, 1f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                    assertPixel(255, 255, 255);

                    triBuf.clear();
                    triBuf.put(new float[] { -1f, -1f, -30f, 3f, -1f, -30f, -1f, 3f, -30f }).flip();
                    glBufferData(GL_ARRAY_BUFFER, triBuf, GL_STATIC_DRAW);
                    glUniform1i(glGetUniformLocation(program, "u_VsLodOcclusion"), 1);
                    glClearColor(0f, 0f, 1f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                    assertPixel(255, 255, 255);
                    assertEquals(GL_NO_ERROR, glGetError());
                }
            } finally {
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                glUseProgram(0);
                glActiveTexture(GL_TEXTURE0);
                shadowMap.close();
                glDeleteBuffers(vbo);
                glDeleteFramebuffers(fbo);
                glDeleteTextures(fboColor);
                glDeleteTextures(white2D);
                glDeleteTextures(lodDepthTex);
                glDeleteTextures(dummyFloatTboTex);
                glDeleteBuffers(dummyTbo);
                glDeleteVertexArrays(vao);
            }
        } finally {
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void assertPixel(final int expectedR, final int expectedG, final int expectedB) {
        final ByteBuffer rgba = BufferUtils.createByteBuffer(4);
        glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        assertEquals(expectedR, rgba.get(0) & 0xFF);
        assertEquals(expectedG, rgba.get(1) & 0xFF);
        assertEquals(expectedB, rgba.get(2) & 0xFF);
    }

    private static String readShader(final String relativePath) throws IOException {
        final String fullPath = "/assets/minecraft/shaders/" + relativePath;
        try (InputStream stream = VanillaLodShaderTest.class.getResourceAsStream(fullPath)) {
            assertNotNull(stream, "Missing shader resource " + fullPath);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String expandImports(final String source) throws IOException {
        final Matcher matcher = MOJ_IMPORT.matcher(source);
        final StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            final String included = expandImports(readShader("include/" + matcher.group(1)));
            final String stripped = VERSION_LINE.matcher(included).replaceAll("");
            matcher.appendReplacement(sb, Matcher.quoteReplacement(stripped));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
