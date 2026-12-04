package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.valkyrienskies.mod.common.render.light.ShipShadowMap;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.compat.lod.LodCompat;

final class ShipBatchedShaderCache {

    private static final Logger LOGGER = LogManager.getLogger("Valkyrien Skies Batched Shaders");

    static final int FEAT_LOD_OCCLUSION = 1 << 0;
    static final int FEAT_DYNAMIC_LIGHT = 1 << 1;
    static final int FEAT_SHIP_GLOW = 1 << 2;
    static final int FEAT_SHIP_SHADOWS = 1 << 3;
    static final int FEAT_BETTER_SHADING = 1 << 4;

    private static final Pattern VERSION_LINE = Pattern.compile("(?m)^(#version[^\\n]*\\r?\\n?)");
    private static final Pattern MOJ_IMPORT = Pattern.compile("(?m)^#moj_import <([^>]+)>\\s*$");

    static final class CompiledProgram {
        final int programId;
        final int uModelViewMat;
        final int uProjMat;
        final int uChunkOffset;
        final int uColorModulator;
        final int uFogStart;
        final int uFogEnd;
        final int uFogColor;
        final int uFogShape;

        final int uLocalToCameraRel;
        final int uRenderOrigin;
        final int uShipEmitterCount;
        final int uShipShadeStrength;
        final int uShipShadowStrength;
        final int uShipShadowSoftness;
        final int uShipShadowBlurGrowth;
        final int uShipShadowMap;
        final int uShipShadowCompare;
        final int uShipShadowMapEnabled;
        final int uShipShadowOrigin;
        final int uShipShadowHeight;
        final int uShipShadowCascades;

        final int uLodOcclusion;
        final int uLodViewport;
        final int uLodDepthParams;
        final int uLodEmptyDepth;

        CompiledProgram(final int programId) {
            this.programId = programId;
            this.uModelViewMat = GL20.glGetUniformLocation(programId, "ModelViewMat");
            this.uProjMat = GL20.glGetUniformLocation(programId, "ProjMat");
            this.uChunkOffset = GL20.glGetUniformLocation(programId, "ChunkOffset");
            this.uColorModulator = GL20.glGetUniformLocation(programId, "ColorModulator");
            this.uFogStart = GL20.glGetUniformLocation(programId, "FogStart");
            this.uFogEnd = GL20.glGetUniformLocation(programId, "FogEnd");
            this.uFogColor = GL20.glGetUniformLocation(programId, "FogColor");
            this.uFogShape = GL20.glGetUniformLocation(programId, "FogShape");

            this.uLocalToCameraRel = GL20.glGetUniformLocation(programId, "u_VsLocalToCameraRel");
            this.uRenderOrigin = GL20.glGetUniformLocation(programId, "u_VsRenderOrigin");
            this.uShipEmitterCount = GL20.glGetUniformLocation(programId, "u_VsShipEmitterCount");
            this.uShipShadeStrength = GL20.glGetUniformLocation(programId, "u_VsShipShadeStrength");
            this.uShipShadowStrength = GL20.glGetUniformLocation(programId, "u_VsShipShadowStrength");
            this.uShipShadowSoftness = GL20.glGetUniformLocation(programId, "u_VsShipShadowSoftness");
            this.uShipShadowBlurGrowth = GL20.glGetUniformLocation(programId, "u_VsShipShadowBlurGrowth");
            this.uShipShadowMap = GL20.glGetUniformLocation(programId, "u_VsShipShadowMap");
            this.uShipShadowCompare = GL20.glGetUniformLocation(programId, "u_VsShipShadowCompare");
            this.uShipShadowMapEnabled = GL20.glGetUniformLocation(programId, "u_VsShipShadowMapEnabled");
            this.uShipShadowOrigin = GL20.glGetUniformLocation(programId, "u_VsShipShadowOrigin");
            this.uShipShadowHeight = GL20.glGetUniformLocation(programId, "u_VsShipShadowHeight");
            this.uShipShadowCascades = GL20.glGetUniformLocation(programId, "u_VsShipShadowCascades");

            this.uLodOcclusion = GL20.glGetUniformLocation(programId, "u_VsLodOcclusion");
            this.uLodViewport = GL20.glGetUniformLocation(programId, "u_VsLodViewport");
            this.uLodDepthParams = GL20.glGetUniformLocation(programId, "u_VsLodDepthParams");
            this.uLodEmptyDepth = GL20.glGetUniformLocation(programId, "u_VsLodEmptyDepth");
        }
    }

    private final Int2ObjectOpenHashMap<CompiledProgram> programs = new Int2ObjectOpenHashMap<>();
    private final Set<Integer> failedKeys = new HashSet<>();
    private final Map<String, String> sourceCache = new HashMap<>();

    CompiledProgram get(final int layerIndex, final int featureMask) {
        final String[] pair = shaderNamesForLayer(layerIndex);
        if (pair == null) {
            return null;
        }
        final int key = (layerIndex << 8) | (featureMask & 0xFF);
        final CompiledProgram cached = programs.get(key);
        if (cached != null) {
            return cached;
        }
        if (failedKeys.contains(key)) {
            return null;
        }
        final CompiledProgram compiled = compileVariant(pair[0], pair[1], featureMask);
        if (compiled == null) {
            failedKeys.add(key);
            return null;
        }
        programs.put(key, compiled);
        return compiled;
    }

    void clear() {
        for (final CompiledProgram program : programs.values()) {
            GL20.glDeleteProgram(program.programId);
        }
        programs.clear();
        failedKeys.clear();
        sourceCache.clear();
    }

    static String[] shaderNamesForLayer(final int layerIndex) {
        return switch (layerIndex) {
            case 0 -> new String[] { "core/rendertype_ship_batched_solid.vsh", "core/rendertype_ship_batched_solid.fsh" };
            case 1 -> new String[] { "core/rendertype_ship_batched_cutout_mipped.vsh", "core/rendertype_ship_batched_cutout_mipped.fsh" };
            case 2 -> new String[] { "core/rendertype_ship_batched_cutout.vsh", "core/rendertype_ship_batched_cutout.fsh" };
            case 3 -> new String[] { "core/rendertype_ship_batched_translucent.vsh", "core/rendertype_ship_batched_solid.fsh" };
            default -> null;
        };
    }

    static String definesForMask(final int featureMask) {
        final StringBuilder sb = new StringBuilder(128);
        sb.append("#define VS_BATCHED_SPECIALIZED\n");
        if ((featureMask & FEAT_LOD_OCCLUSION) != 0) sb.append("#define VS_LOD_OCCLUSION\n");
        if ((featureMask & FEAT_DYNAMIC_LIGHT) != 0) sb.append("#define VS_DYNAMIC_LIGHT\n");
        if ((featureMask & FEAT_SHIP_GLOW) != 0) sb.append("#define VS_SHIP_GLOW\n");
        if ((featureMask & FEAT_SHIP_SHADOWS) != 0) sb.append("#define VS_SHIP_SHADOWS\n");
        if ((featureMask & FEAT_BETTER_SHADING) != 0) sb.append("#define VS_BETTER_SHADING\n");
        return sb.toString();
    }

    static String preprocess(final String rawSource, final String defines,
        final Function<String, String> includeLoader) {
        final String expanded = expandImports(rawSource, includeLoader);
        if (defines == null || defines.isEmpty()) {
            return expanded;
        }
        final Matcher m = VERSION_LINE.matcher(expanded);
        if (m.find()) {
            final String version = m.group(1);
            final String injected = version.endsWith("\n") ? version + defines : version + "\n" + defines;
            return expanded.substring(0, m.start()) + injected + expanded.substring(m.end());
        }
        return defines + expanded;
    }

    private static String expandImports(final String source, final Function<String, String> includeLoader) {
        final Matcher m = MOJ_IMPORT.matcher(source);
        if (!m.find()) {
            return source;
        }
        final StringBuilder sb = new StringBuilder(source.length() + 1024);
        int last = 0;
        do {
            sb.append(source, last, m.start());
            final String includeName = m.group(1);
            final String includeRaw = includeLoader.apply(includeName);
            final String includeExpanded = expandImports(includeRaw, includeLoader)
                .replaceAll("(?m)^#version[^\\n]*\\r?\\n?", "");
            sb.append(includeExpanded);
            if (!includeExpanded.endsWith("\n")) {
                sb.append('\n');
            }
            last = m.end();
        } while (m.find());
        sb.append(source, last, source.length());
        return sb.toString();
    }

    private CompiledProgram compileVariant(final String vertexPath, final String fragmentPath,
        final int featureMask) {
        final int vs;
        final int fs;
        try {
            final String defines = definesForMask(featureMask);
            final String vSrc = preprocess(loadShaderText(vertexPath), defines, this::loadIncludeText);
            final String fSrc = preprocess(loadShaderText(fragmentPath), defines, this::loadIncludeText);
            vs = compileShader(GL20.GL_VERTEX_SHADER, vertexPath, vSrc);
            try {
                fs = compileShader(GL20.GL_FRAGMENT_SHADER, fragmentPath, fSrc);
            } catch (final RuntimeException e) {
                GL20.glDeleteShader(vs);
                throw e;
            }
        } catch (final RuntimeException e) {
            LOGGER.error("Failed to compile specialized batched shader ({} / {}, mask={})",
                vertexPath, fragmentPath, featureMask, e);
            return null;
        }

        final int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vs);
        GL20.glAttachShader(program, fs);

        GL20.glBindAttribLocation(program, 0, "Position");
        GL20.glBindAttribLocation(program, 1, "Color");
        GL20.glBindAttribLocation(program, 2, "UV0");
        GL20.glBindAttribLocation(program, 3, "UV2");
        GL20.glBindAttribLocation(program, 4, "Normal");
        GL30.glBindFragDataLocation(program, 0, "fragColor");

        GL20.glLinkProgram(program);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);

        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            final String log = GL20.glGetProgramInfoLog(program);
            GL20.glDeleteProgram(program);
            LOGGER.error("Failed to link specialized batched shader ({} / {}, mask={}): {}",
                vertexPath, fragmentPath, featureMask, log);
            return null;
        }

        final int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL20.glUseProgram(program);
        setSamplerUnit(program, "Sampler0", 0);
        setSamplerUnit(program, "Sampler2", 2);
        setSamplerUnit(program, "u_VsLightSections", VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT);
        setSamplerUnit(program, "u_VsLightLut", VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        setSamplerUnit(program, "u_VsShipEmitters", VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setSamplerUnit(program, "u_VsLodDepth", LodCompat.DEPTH_TEXTURE_UNIT);
        setSamplerUnit(program, "u_VsShipShadowMap", ShipShadowMap.TEXTURE_UNIT);
        setSamplerUnit(program, "u_VsShipShadowCompare", ShipShadowMap.COMPARISON_TEXTURE_UNIT);
        GL20.glUseProgram(prevProgram);

        return new CompiledProgram(program);
    }

    private static void setSamplerUnit(final int program, final String name, final int unit) {
        final int loc = GL20.glGetUniformLocation(program, name);
        if (loc >= 0) {
            GL20.glUniform1i(loc, unit);
        }
    }

    private static int compileShader(final int type, final String name, final String source) {
        final int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            final String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("Shader compile failed for " + name + ": " + log);
        }
        return shader;
    }

    private String loadIncludeText(final String includeName) {
        return loadShaderText("include/" + includeName);
    }

    String loadShaderText(final String relativePath) {
        final String cached = sourceCache.get(relativePath);
        if (cached != null) {
            return cached;
        }
        final String loaded = readShaderResource(relativePath);
        sourceCache.put(relativePath, loaded);
        return loaded;
    }

    static String readShaderResource(final String relativePath) {
        try {
            final Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                final ResourceManager manager = mc.getResourceManager();
                if (manager != null) {
                    final var res = manager.getResource(new ResourceLocation("minecraft", "shaders/" + relativePath));
                    if (res.isPresent()) {
                        try (InputStream stream = res.get().open()) {
                            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                        }
                    }
                }
            }
        } catch (final Throwable ignored) {
            // Fall back to classpath loading (for headless tests or early init).
        }

        final String cpPath = "/assets/minecraft/shaders/" + relativePath;
        try (InputStream stream = ShipBatchedShaderCache.class.getResourceAsStream(cpPath)) {
            if (stream == null) {
                throw new IllegalStateException("Missing shader resource: " + cpPath);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new IllegalStateException("Failed reading shader resource: " + cpPath, e);
        }
    }
}
