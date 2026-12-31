package org.valkyrienskies.mod.common.fluid;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.flooding.shaders.ShaderFluidFog;
import org.valkyrienskies.mod.compat.iris.IrisCompat;

public final class ExteriorFluidFog {
    private static final ExteriorFluidField FIELD = new ExteriorFluidField();
    private static final Matrix4f INVERSE = new Matrix4f();
    private static ShaderInstance shader;
    private static int depthTexture;
    private static int depthWidth, depthHeight;
    private static int vertexArray;
    private static boolean framePending;
    private static boolean drewFog;
    private static long fadeStart = -1;
    private static final int DRAW_FOG = 0, WRITE_PATH = 1, DRAW_LAVA = 2;
    private static final IntBuffer VIEWPORT_BUFFER = BufferUtils.createIntBuffer(4);
    private static final ByteBuffer COLOR_MASK_BUFFER = BufferUtils.createByteBuffer(4);
    private static final Int2ObjectOpenHashMap<WaterFieldUniforms> WATER_FIELD_UNIFORMS = new Int2ObjectOpenHashMap<>();
    private static int cachedWorldWaterProgram = -1;
    private static int cachedWorldWaterLocation = -1;
    private record WaterFieldUniforms(int worldWater, int waterCamera, int waterOffset) { }

    private ExteriorFluidFog() { }

    public static void clearUniformCache() {
        WATER_FIELD_UNIFORMS.clear();
        cachedWorldWaterProgram = -1;
        cachedWorldWaterLocation = -1;
    }

    public static boolean needsRenderForCamera() {
        if (!framePending || shader == null || !VSGameConfig.CLIENT.getRenderFloodedFluidFog()
            || !VSGameConfig.CLIENT.getRenderFluidOcclusion()) return false;
        final var minecraft = Minecraft.getInstance();
        final var level = minecraft.level;
        if (level == null) { clear(); return false; }
        final var camera = minecraft.gameRenderer.getMainCamera().getPosition();
        final var position = BlockPos.containing(camera);
        final var ambient = level.getFluidState(position);
        final boolean supported = ambient.is(FluidTags.WATER) || ambient.is(FluidTags.LAVA);
        final boolean submerged = supported && camera.y < position.getY() + ambient.getHeight(level, position);
        if ((!ambient.isEmpty() && !supported)
            || !FluidOcclusionRenderer.hasActiveCandidates(VSGameUtilsKt.getShipObjectWorld(level), camera)
            || (submerged && !CameraFluidState.sample(level, camera, ambient, true).dryDomain())) {
            framePending = false;
            return false;
        }
        return true;
    }

    public static void setShader(final ShaderInstance value) { clear(); shader = value; }

    public static void beginFrame(final Matrix4f projection, final Matrix4f view) {
        INVERSE.set(projection).mul(view).invert();
        if (!drewFog) fadeStart = -1;
        drewFog = false;
        framePending = true;
    }

    public static void dirtySection(final int x, final int y, final int z) { FIELD.dirty(x, y, z); }

    public static void beforeTranslucency() {
        if (LoadedMods.getIris() && IrisCompat.isIrisShaderActive()) return;
        if (!needsRenderForCamera()) return;
        final int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        final var target = Minecraft.getInstance().getMainRenderTarget();
        if (draw != 0) { renderWithKnownDraw(target.frameBufferId, target.width, target.height, draw); return; }
        final int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.frameBufferId);
        try { renderWithKnownDraw(target.frameBufferId, target.width, target.height, target.frameBufferId); }
        finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        }
    }

    public static void clear() {
        if (LoadedMods.getIris()) ShaderFluidFog.clear();
        clearUniformCache();
        FIELD.close();
        fadeStart = -1;
        drewFog = false;
        if (depthTexture != 0) GlStateManager._deleteTexture(depthTexture);
        if (vertexArray != 0) GL30.glDeleteVertexArrays(vertexArray);
        depthTexture = vertexArray = 0;
        depthWidth = depthHeight = 0;
        framePending = false;
    }

    public static void renderToShaderTarget(final int framebuffer, final int width, final int height) {
        drawToShaderTarget(framebuffer, width, height, DRAW_FOG, 0);
    }

    public static boolean renderDistance(final int framebuffer, final int width, final int height) {
        return drawToShaderTarget(framebuffer, width, height, WRITE_PATH, 0);
    }

    public static void renderLavaToShaderTarget(final int framebuffer, final int width, final int height,
        final int pathTexture) {
        if (FIELD.hasLava()) drawToShaderTarget(framebuffer, width, height, DRAW_LAVA, pathTexture);
    }

    private static boolean drawToShaderTarget(final int framebuffer, final int width, final int height,
        final int mode, final int pathTexture) {
        if (mode != DRAW_LAVA && !needsRenderForCamera()) return false;
        final int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        final int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        try {
            return renderWithKnownDraw(framebuffer, width, height, framebuffer, mode, pathTexture);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        }
    }

    public static void bindWaterField(final int program, final int unit) {
        final WaterFieldUniforms uniforms = WATER_FIELD_UNIFORMS.computeIfAbsent(program, p -> new WaterFieldUniforms(
            GL20.glGetUniformLocation(p, "vs_ExteriorWorldWater"),
            GL20.glGetUniformLocation(p, "vs_WaterCamera"),
            GL20.glGetUniformLocation(p, "vs_WaterOffset")));
        final var minimum = FIELD.minimum();
        final var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
        GL33.glBindSampler(unit, 0);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, FIELD.texture());
        if (uniforms.worldWater >= 0) GL20.glUniform1i(uniforms.worldWater, unit);
        if (uniforms.waterCamera >= 0) {
            GL20.glUniform3f(uniforms.waterCamera,
                (float) (camera.x - minimum.getX() * 16.0), (float) (camera.y - minimum.getY() * 16.0),
                (float) (camera.z - minimum.getZ() * 16.0));
        }
        if (uniforms.waterOffset >= 0) {
            GL20.glUniform3f(uniforms.waterOffset,
                Math.floorMod(minimum.getX() * 16, ExteriorFluidField.SIZE),
                Math.floorMod(minimum.getY() * 16, ExteriorFluidField.SIZE),
                Math.floorMod(minimum.getZ() * 16, ExteriorFluidField.SIZE));
        }
    }

    private static void copyDepth(final RenderTarget target) {
        if (depthTexture == 0) depthTexture = GlStateManager._genTexture();
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GlStateManager._bindTexture(depthTexture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
        if (depthWidth != target.width || depthHeight != target.height) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, target.width, target.height,
                0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, (ByteBuffer) null);
            depthWidth = target.width; depthHeight = target.height;
        }
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, target.width, target.height);
    }

    public static void render() {
        if (LoadedMods.getIris() && IrisCompat.isIrisShaderActive()) return;
        if (!needsRenderForCamera()) return;
        final var target = Minecraft.getInstance().getMainRenderTarget();
        renderWithKnownDraw(target.frameBufferId, target.width, target.height, -1);
    }

    private static void renderWithKnownDraw(final int framebuffer, final int width, final int height,
        final int knownDrawFramebuffer) {
        renderWithKnownDraw(framebuffer, width, height, knownDrawFramebuffer, DRAW_FOG, 0);
    }

    private static boolean renderWithKnownDraw(final int framebuffer, final int width, final int height,
        final int knownDrawFramebuffer, final int mode, final int pathTexture) {
        if ((mode != DRAW_LAVA && !framePending) || shader == null || !VSGameConfig.CLIENT.getRenderFloodedFluidFog()
            || !VSGameConfig.CLIENT.getRenderFluidOcclusion()) return false;
        final var minecraft = Minecraft.getInstance();
        final var level = minecraft.level;
        if (level == null) { clear(); return false; }
        final var target = minecraft.getMainRenderTarget();
        final int currentDraw = knownDrawFramebuffer >= 0
            ? knownDrawFramebuffer
            : GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (currentDraw != framebuffer) return false;
        framePending = false;
        final var camera = minecraft.gameRenderer.getMainCamera().getPosition();
        final var position = BlockPos.containing(camera);
        final int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        final int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        final int previousArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        final int readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        final IntBuffer viewport = VIEWPORT_BUFFER;
        viewport.clear();
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        final ByteBuffer colorMask = COLOR_MASK_BUFFER;
        colorMask.clear();
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, colorMask);
        final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND), depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE), depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        final int srcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        final int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        final int texture0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final int sampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
        GlStateManager._activeTexture(GL13.GL_TEXTURE1);
        final int texture1 = GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);
        final int sampler1 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
        try (final var masks = new FluidOcclusionTextureState()) {
            GL33.glBindSampler(0, 0); GL33.glBindSampler(1, 0);
            if (mode == DRAW_LAVA) {
                shader.setSampler("SceneDepth", pathTexture);
            } else {
                if (!FIELD.update(level, position)) return false;
                if (vertexArray == 0) vertexArray = GL30.glGenVertexArrays();
                copyDepth(target);
                shader.setSampler("SceneDepth", depthTexture);
                shader.safeGetUniform("InverseViewProjection").set(INVERSE);
                final var minimum = FIELD.minimum();
                shader.safeGetUniform("WaterGridOffset").set((float) Math.floorMod(minimum.getX() * 16, ExteriorFluidField.SIZE),
                    (float) Math.floorMod(minimum.getY() * 16, ExteriorFluidField.SIZE),
                    (float) Math.floorMod(minimum.getZ() * 16, ExteriorFluidField.SIZE));
                shader.safeGetUniform("CameraInWaterGrid").set((float) (camera.x - minimum.getX() * 16.0),
                    (float) (camera.y - minimum.getY() * 16.0), (float) (camera.z - minimum.getZ() * 16.0));
                final int color = level.getBiome(position).value().getWaterFogColor();
                shader.safeGetUniform("WaterFogColor").set(((color >> 16) & 255) / 255.0F,
                    ((color >> 8) & 255) / 255.0F, (color & 255) / 255.0F);
                final long now = Util.getMillis();
                if (fadeStart < 0) fadeStart = now;
                shader.safeGetUniform("FogStrength").set(Math.min(1.0F, (now - fadeStart) / 200.0F));
            }
            shader.safeGetUniform("FogMode").set(mode);
            shader.apply();
            if (LoadedMods.getIris() && IrisCompat.isIrisShaderActive()) IrisCompat.unlockDepthColor();
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, FIELD.texture());
            final int shaderId = shader.getId();
            if (cachedWorldWaterProgram != shaderId) {
                cachedWorldWaterProgram = shaderId;
                cachedWorldWaterLocation = GL20.glGetUniformLocation(shaderId, "WorldWater");
            }
            if (cachedWorldWaterLocation >= 0) GL20.glUniform1i(cachedWorldWaterLocation, 1);
            if (mode != DRAW_LAVA) {
                FluidOcclusionRenderer.setupForProgram(shaderId, level, camera.x, camera.y, camera.z);
            }
            if (mode == WRITE_PATH) RenderSystem.disableBlend(); else RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
            RenderSystem.disableDepthTest(); RenderSystem.depthMask(false); RenderSystem.disableCull();
            RenderSystem.colorMask(true, true, true, false);
            RenderSystem.viewport(0, 0, width, height);
            GL30.glBindVertexArray(vertexArray);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            drewFog = true;
            shader.clear();
            return true;
        } finally {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0); GlStateManager._bindTexture(texture0);
            GL33.glBindSampler(0, sampler0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1); GL11.glBindTexture(GL12.GL_TEXTURE_3D, texture1);
            GL33.glBindSampler(1, sampler1);
            GlStateManager._activeTexture(active);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL30.glBindVertexArray(previousArray);
            GlStateManager._glUseProgram(previousProgram);
            RenderSystem.blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
            RenderSystem.depthMask(depthWrite);
            RenderSystem.colorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
            RenderSystem.viewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
        }
    }
}
