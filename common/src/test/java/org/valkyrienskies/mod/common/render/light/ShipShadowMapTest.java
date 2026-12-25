package org.valkyrienskies.mod.common.render.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import static org.lwjgl.opengl.GL11.GL_FALSE;
import static org.lwjgl.opengl.GL11.GL_FLOAT;
import static org.lwjgl.opengl.GL11.GL_NEAREST;
import static org.lwjgl.opengl.GL11.GL_NO_ERROR;
import static org.lwjgl.opengl.GL11.GL_RGBA;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.opengl.GL11.GL_TRUE;
import static org.lwjgl.opengl.GL11.glBindTexture;
import static org.lwjgl.opengl.GL11.glDeleteTextures;
import static org.lwjgl.opengl.GL11.glDrawArrays;
import static org.lwjgl.opengl.GL11.glGenTextures;
import static org.lwjgl.opengl.GL11.glGetError;
import static org.lwjgl.opengl.GL11.glReadPixels;
import static org.lwjgl.opengl.GL11.glTexImage2D;
import static org.lwjgl.opengl.GL11.glTexParameteri;
import static org.lwjgl.opengl.GL11.glViewport;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.GL_COMPILE_STATUS;
import static org.lwjgl.opengl.GL20.GL_FRAGMENT_SHADER;
import static org.lwjgl.opengl.GL20.GL_LINK_STATUS;
import static org.lwjgl.opengl.GL20.GL_VALIDATE_STATUS;
import static org.lwjgl.opengl.GL20.GL_VERTEX_SHADER;
import static org.lwjgl.opengl.GL20.glAttachShader;
import static org.lwjgl.opengl.GL20.glCompileShader;
import static org.lwjgl.opengl.GL20.glCreateProgram;
import static org.lwjgl.opengl.GL20.glCreateShader;
import static org.lwjgl.opengl.GL20.glDeleteProgram;
import static org.lwjgl.opengl.GL20.glDeleteShader;
import static org.lwjgl.opengl.GL20.glGetProgramInfoLog;
import static org.lwjgl.opengl.GL20.glGetProgrami;
import static org.lwjgl.opengl.GL20.glGetShaderInfoLog;
import static org.lwjgl.opengl.GL20.glGetShaderi;
import static org.lwjgl.opengl.GL20.glGetUniformLocation;
import static org.lwjgl.opengl.GL20.glLinkProgram;
import static org.lwjgl.opengl.GL20.glShaderSource;
import static org.lwjgl.opengl.GL20.glUniform1f;
import static org.lwjgl.opengl.GL20.glUniform3f;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL20.glValidateProgram;
import static org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;
import static org.lwjgl.opengl.GL30.glBindFramebuffer;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glCheckFramebufferStatus;
import static org.lwjgl.opengl.GL30.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30.glFramebufferTexture2D;
import static org.lwjgl.opengl.GL30.glGenFramebuffers;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;
import static org.lwjgl.opengl.GL33.glBindSampler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

class ShipShadowMapTest {

    private static String readResource(final String path) throws IOException {
        try (InputStream stream = ShipShadowMapTest.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    @Test
    void shaderCopiesStayInSync() throws IOException {
        final String vanillaInclude = readResource("/assets/minecraft/shaders/include/vs_ship_shadows.glsl");
        final String sodiumInclude = readResource("/assets/valkyrienskies/shaders/include/ship_shadows.glsl");
        assertEquals(vanillaInclude, sodiumInclude,
            "vs_ship_shadows.glsl and ship_shadows.glsl must remain identical");
    }

    @Test
    @EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
    void stackedAndHighShipShadowsOnGpu() throws IOException {
        assertTrue(glfwInit(), "GLFW init failed");
        long window = 0L;
        try {
            glfwDefaultWindowHints();
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            window = glfwCreateWindow(64, 64, "ship-shadow-test", 0L, 0L);
            assertNotEquals(0L, window, "Failed to create OpenGL 3.3 Core window");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();

            final String shadowInclude = readResource("/assets/minecraft/shaders/include/vs_ship_shadows.glsl");
            final String vertexSource = """
                #version 150
                void main() {
                    vec2 pos = vec2((gl_VertexID & 1) * 4.0 - 1.0, (gl_VertexID >> 1) * 4.0 - 1.0);
                    gl_Position = vec4(pos, 0.0, 1.0);
                }
                """;
            final String fragmentSource = "#version 150\n"
                + shadowInclude
                + """
                uniform sampler2D u_TestLightmap;
                uniform vec3 u_TestPos;
                uniform vec3 u_TestNormal;
                out vec4 fragColor;
                void main() {
                    float vis = vs_shipSkyVisibility(u_TestPos, u_TestNormal);
                    vec3 surface = vs_shipSurfaceLight(u_TestLightmap, vec2(0.5, 0.75),
                        u_TestPos, u_TestNormal, 0.8, 0.8);
                    fragColor = vec4(vis, surface);
                }
                """;

            final int program = linkProgram(vertexSource, fragmentSource);
            final int vao = glGenVertexArrays();
            final int fbo = glGenFramebuffers();
            final int fboTex = glGenTextures();
            final int lightmap = glGenTextures();
            final ShipShadowMap shadowMap = new ShipShadowMap();
            try {
                glBindTexture(GL_TEXTURE_2D, fboTex);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 1, 1, 0, GL_RGBA, GL_FLOAT, 0L);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboTex, 0);
                assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, lightmap);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 1, 2, 0, GL_RGBA, GL_FLOAT,
                    new float[]{0, 0.5f, 1, 1, 1, 1, 1, 1});
                glBindVertexArray(vao);

                final int uSoftness = glGetUniformLocation(program, "u_VsShipShadowSoftness");
                final int uBlurGrowth = glGetUniformLocation(program, "u_VsShipShadowBlurGrowth");
                final int uStrength = glGetUniformLocation(program, "u_VsShipShadowStrength");
                final int uTestPos = glGetUniformLocation(program, "u_TestPos");
                final int uTestNormal = glGetUniformLocation(program, "u_TestNormal");

                final ShipShadowMapLayout layout = new ShipShadowMapLayout();
                layout.update(0.0, 0.0, 0.0, -10.0, 80.0, 16);

                renderWorldBoxes(shadowMap, layout, new float[][] {
                    { 0f, 6.5f, 0f, 6f, 0.5f, 6f },
                    { 0f, 60.5f, 0f, 2f, 0.5f, 2f }
                });

                glUseProgram(program);
                shadowMap.bind(program, layout, true);
                glUniform1f(uSoftness, 0.35f);
                glUniform1f(uBlurGrowth, 0.08f);
                glUniform1f(uStrength, 1.0f);
                glValidateProgram(program);
                assertEquals(GL_TRUE, glGetProgrami(program, GL_VALIDATE_STATUS),
                    glGetProgramInfoLog(program));

                final float groundUnderBoth = sampleVis(fbo, program, uTestPos, uTestNormal, 0f, 0.04f, 0f);
                final float groundLowerOnly = sampleVis(fbo, program, uTestPos, uTestNormal, 4f, 0.04f, 0f);
                final float groundOutside = sampleVis(fbo, program, uTestPos, uTestNormal, 7.5f, 0.04f, 0f);
                assertTrue(groundUnderBoth < 0.05f,
                    "Ground under both stacked ships must stay dark, got " + groundUnderBoth);
                assertTrue(groundLowerOnly < 0.05f,
                    "Ground under lower ship alone must stay dark, got " + groundLowerOnly);
                assertTrue(Math.abs(groundUnderBoth - groundLowerOnly) < 0.05f,
                    "Upper ship must not brighten lower ship ground shadow: both="
                        + groundUnderBoth + " lowerOnly=" + groundLowerOnly);
                assertTrue(groundOutside > 0.95f,
                    "Ground outside lower ship and upper penumbra must be sunlit, got " + groundOutside);

                final float deckCenter = sampleVis(fbo, program, uTestPos, uTestNormal, 0f, 7.04f, 0f);
                final float deckEdge = sampleVis(fbo, program, uTestPos, uTestNormal, 2.05f, 7.04f, 0f);
                final float deckOuter = sampleVis(fbo, program, uTestPos, uTestNormal, 4.0f, 7.04f, 0f);
                assertTrue(deckCenter < 0.90f,
                    "Upper ship must cast shadow onto lower ship deck, got " + deckCenter);
                assertTrue(deckCenter <= deckEdge + 0.02f,
                    "Lower ship deck shadow center must not be brighter than edge: center="
                        + deckCenter + " edge=" + deckEdge);
                assertTrue(deckEdge <= deckOuter + 0.02f,
                    "Lower ship deck shadow must brighten outward: edge="
                        + deckEdge + " outer=" + deckOuter);

                renderWorldBoxes(shadowMap, layout, new float[][] {
                    { 0f, 6.5f, 0f, 12f, 0.5f, 12f },
                    { 0f, 60.5f, 0f, 2f, 0.5f, 2f }
                });
                shadowMap.bind(program, layout, true);
                final float wideDeckClear = sampleVis(fbo, program, uTestPos, uTestNormal, 10.0f, 7.04f, 0f);
                assertTrue(wideDeckClear > 0.98f,
                    "Lower ship deck outside upper penumbra must not self-shadow, got " + wideDeckClear);

                renderWorldBoxes(shadowMap, layout, new float[][] {
                    { 0f, 60.5f, 0f, 2f, 0.5f, 2f }
                });
                shadowMap.bind(program, layout, true);
                final float highCenter = sampleVis(fbo, program, uTestPos, uTestNormal, 0f, 0.04f, 0f);
                final float highEdge = sampleVis(fbo, program, uTestPos, uTestNormal, 2.05f, 0.04f, 0f);
                final float highPenumbra = sampleVis(fbo, program, uTestPos, uTestNormal, 4.5f, 0.04f, 0f);
                final float highClear = sampleVis(fbo, program, uTestPos, uTestNormal, 8.5f, 0.04f, 0f);
                assertTrue(highCenter < 0.90f,
                    "Standalone high ship must cast ground shadow, got " + highCenter);
                assertTrue(highCenter <= highEdge + 0.02f,
                    "High ship shadow center must not be brighter than edge (no hollow ring): center="
                        + highCenter + " edge=" + highEdge);
                assertTrue(highEdge <= highPenumbra + 0.02f,
                    "High ship shadow must brighten monotonically outward: edge="
                        + highEdge + " penumbra=" + highPenumbra);
                assertTrue(highClear > 0.99f,
                    "High ship shadow must clear to full sunlight outside penumbra, got " + highClear);

                renderWorldBoxes(shadowMap, layout, new float[][] {
                    { 0f, 6.5f, 0f, 5f, 0.5f, 5f },
                    { 0f, 60.5f, 0f, 5f, 0.5f, 5f }
                });
                shadowMap.bind(program, layout, true);
                final float sameInside = sampleVis(fbo, program, uTestPos, uTestNormal, 0f, 0.04f, 0f);
                final float sameB1 = sampleVis(fbo, program, uTestPos, uTestNormal, 5.75f, 0.04f, 0f);
                final float sameB2 = sampleVis(fbo, program, uTestPos, uTestNormal, 5.95f, 0.04f, 0f);
                assertTrue(sameInside < 0.05f,
                    "Same-footprint stacked ships ground shadow interior must stay dark, got " + sameInside);
                assertTrue(sameB1 <= sameB2 + 0.05f,
                    "Lower-to-upper penumbra transition must stay monotonic: 5.75=" + sameB1 + " 5.95=" + sameB2);
                assertTrue(Math.abs(sameB2 - sameB1) < 0.15f,
                    "Lower-to-upper penumbra transition must stay smooth without hard step: 5.75="
                        + sameB1 + " 5.95=" + sameB2);

                for (final float height : new float[]{3f, 20f}) {
                    final float half = height == 3f ? 0.5f : 2.5f;
                    renderWorldBoxes(shadowMap, layout, new float[][] {
                        { 0f, height + 0.5f, 0f, half, 0.5f, half }
                    });
                    shadowMap.bind(program, layout, true);
                    for (int side = 0; side < 4; side++) {
                        final int dx = side < 2 ? 1 - 2 * side : 0;
                        final int dz = side >= 2 ? 5 - 2 * side : 0;
                        float previous = -1;
                        for (int i = 0; i <= 96; i++) {
                            final float distance = half + i / 128f;
                            final float visibility = sampleVis(fbo, program, uTestPos, uTestNormal,
                                distance * dx, 0.04f, distance * dz);
                            assertTrue(previous < 0 || Math.abs(previous - visibility) < 0.1f,
                                "Hard shadow rim at height " + height + " distance " + distance);
                            if (i == 52 && height == 20f) {
                                assertTrue(visibility < 0.85f, "Elevated caster lost its penumbra on side " + side);
                            }
                            previous = visibility;
                        }
                    }
                }

                assertEquals(GL_NO_ERROR, glGetError());
            } finally {
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                glUseProgram(0);
                glBindVertexArray(0);
                glBindSampler(ShipShadowMap.COMPARISON_TEXTURE_UNIT, 0);
                glActiveTexture(GL_TEXTURE0);
                shadowMap.close();
                glDeleteFramebuffers(fbo);
                glDeleteTextures(fboTex);
                glDeleteTextures(lightmap);
                glDeleteVertexArrays(vao);
                glDeleteProgram(program);
            }
        } finally {
            if (window != 0L) {
                glfwDestroyWindow(window);
            }
            glfwTerminate();
        }
    }

    private static void renderWorldBoxes(final ShipShadowMap shadowMap, final ShipShadowMapLayout layout,
        final float[][] boxes) {
        final ByteBuffer buf = MemoryUtil.memAlloc(boxes.length * 48);
        try {
            final ShipShadowFrame frame = new ShipShadowFrame();
            frame.begin();
            for (final float[] b : boxes) {
                final AABBd bounds = new AABBd(b[0] - b[3], b[1] - b[4], b[2] - b[5],
                    b[0] + b[3], b[1] + b[4], b[2] + b[5]);
                frame.add(frame.entries().size(), List.of(bounds), bounds, new Matrix4d());
                buf.putFloat(b[0] - (float) layout.originX);
                buf.putFloat(b[1] - (float) layout.originY);
                buf.putFloat(b[2] - (float) layout.originZ);
                buf.putFloat(0f);
                buf.putFloat(b[3]).putFloat(b[4]).putFloat(b[5]).putFloat(0f);
                buf.putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f);
            }
            frame.finish();
            frame.updateCasterHeights(layout);
            buf.flip();
            shadowMap.render(buf, boxes.length, layout);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static float sampleVis(final int fbo, final int program, final int uTestPos, final int uTestNormal,
        final float x, final float y, final float z) {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, 1, 1);
        glUseProgram(program);
        glUniform3f(uTestPos, x, y, z);
        glUniform3f(uTestNormal, 0f, 1f, 0f);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        final float[] pixel = new float[4];
        glReadPixels(0, 0, 1, 1, GL_RGBA, GL_FLOAT, pixel);
        assertEquals(Math.min(0.6f, 0.8f * pixel[0]), pixel[1], 1e-5f);
        assertEquals(Math.min(0.6f, 0.4f + 0.4f * pixel[0]), pixel[2], 1e-5f);
        assertEquals(0.6f, pixel[3], 1e-5f);
        return pixel[0];
    }

    private static int linkProgram(final String vertexSrc, final String fragmentSrc) {
        final int vs = compileShader(GL_VERTEX_SHADER, vertexSrc);
        final int fs;
        try {
            fs = compileShader(GL_FRAGMENT_SHADER, fragmentSrc);
        } catch (RuntimeException e) {
            glDeleteShader(vs);
            throw e;
        }
        final int prog = glCreateProgram();
        glAttachShader(prog, vs);
        glAttachShader(prog, fs);
        glLinkProgram(prog);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if (glGetProgrami(prog, GL_LINK_STATUS) == GL_FALSE) {
            final String log = glGetProgramInfoLog(prog);
            glDeleteProgram(prog);
            throw new IllegalStateException("Program link failed: " + log);
        }
        return prog;
    }

    private static int compileShader(final int type, final String src) {
        final int shader = glCreateShader(type);
        glShaderSource(shader, src);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
            final String log = glGetShaderInfoLog(shader);
            glDeleteShader(shader);
            throw new IllegalStateException("Shader compile failed: " + log);
        }
        return shader;
    }
}
