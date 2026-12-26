package org.valkyrienskies.mod.compat.lod;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.pipeline.RenderTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.mod.api.render.ShipRenderView;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.common.render.batched.DistantShips;
import org.valkyrienskies.mod.compat.LoadedMods;

/**
 * Connects ship rendering to mods that draw distant terrain (LODs).
 *
 * <ul>
 *     <li>The ship shaders drop fragments that are behind LOD terrain, using the LOD mod's depth.</li>
 *     <li>Ships in LOD range use the LOD fog instead of the vanilla fog, which would hide them.</li>
 *     <li>{@link #renderDistanceBlocks()} is part of the player's view distance, which sets how far away the server
 *     sends distant ships.</li>
 * </ul>
 *
 * <p>Distant Horizons is the only backend so far. Another LOD mod can be added as a {@link LodRenderBackend}.
 */
public final class LodCompat {

    public static final int DEPTH_TEXTURE_UNIT = 9;

    private static final Logger LOGGER = LogManager.getLogger("Valkyrien Skies LOD compat");

    private static LodRenderBackend[] backends;
    private static long frame;

    private static volatile long distanceFrame = Long.MIN_VALUE;
    private static int distance;
    private static LodRenderBackend distanceBackend;

    private static final LodDepth DEPTH = new LodDepth();
    private static final float[] FOG = new float[2];
    private static boolean depthBound;
    private static long depthFrame = Long.MIN_VALUE;
    private static boolean depthAvailable;

    private LodCompat() {
    }

    public static void onFrameStart() {
        frame++;
        backends();
    }

    public static long currentFrame() {
        return frame;
    }

    private static LodRenderBackend[] backends() {
        if (backends == null) {
            final List<LodRenderBackend> found = new ArrayList<>();
            if (LoadedMods.getDistantHorizons()) {
                try {
                    found.add(new DhLodBackend());
                    LOGGER.info("Ships will be drawn with Distant Horizons LOD depth and fog");
                } catch (final Throwable t) {
                    LOGGER.error("Could not connect to Distant Horizons. Ships will show through its LOD terrain.", t);
                }
            }
            backends = found.toArray(new LodRenderBackend[0]);
        }
        return backends;
    }

    public static boolean hasActiveBackends() {
        return backends().length > 0;
    }

    /** Remove a backend whose mod threw, so one incompatible version does not break every frame. */
    private static void disable(final LodRenderBackend backend, final Throwable error) {
        LOGGER.error("Disabling {} compat after an error", backend.name(), error);
        try {
            backend.close();
        } catch (final Throwable ignored) {
        }
        final List<LodRenderBackend> kept = new ArrayList<>();
        for (final LodRenderBackend other : backends) {
            if (other != backend) kept.add(other);
        }
        backends = kept.toArray(new LodRenderBackend[0]);
        depthFrame = Long.MIN_VALUE;
        depthAvailable = false;
        distanceBackend = null;
        onRenderDistanceChanged();
    }

    static void onRenderDistanceChanged() {
        distanceFrame = Long.MIN_VALUE;
        DistantShips.markViewDistanceDirty();
    }

    /** Furthest distance, in blocks, at which a LOD mod draws terrain. 0 without an active LOD mod. */
    public static int renderDistanceBlocks() {
        final LodRenderBackend[] active = backends();
        if (active.length == 0) {
            distance = 0;
            distanceBackend = null;
            return 0;
        }
        if (distanceFrame != frame) {
            distanceFrame = frame;
            distance = 0;
            distanceBackend = null;
            for (final LodRenderBackend backend : active) {
                try {
                    final int blocks = backend.renderDistanceBlocks();
                    if (blocks > distance) {
                        distance = blocks;
                        distanceBackend = backend;
                    }
                } catch (final Throwable t) {
                    disable(backend, t);
                    return renderDistanceBlocks();
                }
            }
        }
        return distance;
    }

    /**
     * Distance in blocks beyond which a LOD mod paints over Minecraft's image this frame (DH's vanilla fade). Ships
     * reaching past it are drawn in the deferred pass ({@code ShipBatchRenderer.drawDeferredShips} /
     * {@code LevelRendererVanillaDuck.vs$drawDeferredVanillaShipLayer}), after that pass.
     * {@link Float#POSITIVE_INFINITY} when no LOD mod paints over anything.
     */
    public static float overpaintDistanceBlocks() {
        final LodRenderBackend[] active = backends();
        if (active.length == 0) {
            return Float.POSITIVE_INFINITY;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        // With Fabulous graphics the late hook draws into the weather target, so do not defer. DH turns it off.
        // DH also skips its fade while a shader pack is in use.
        if (Minecraft.useShaderTransparency() || ShipRenderViews.isNestedView()
            || ShipRenderConfig.shaderPackActive()) {
            return Float.POSITIVE_INFINITY;
        }
        float distance = Float.POSITIVE_INFINITY;
        for (final LodRenderBackend backend : active) {
            try {
                distance = Math.min(distance, backend.overpaintDistanceBlocks(minecraft.getFrameTime()));
            } catch (final Throwable t) {
                disable(backend, t);
                return Float.POSITIVE_INFINITY;
            }
        }
        return distance;
    }

    public static float nearClipDistanceBlocks() {
        final LodRenderBackend[] active = backends();
        if (active.length == 0 || ShipRenderViews.isNestedView()) {
            return Float.POSITIVE_INFINITY;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        float distance = Float.POSITIVE_INFINITY;
        for (final LodRenderBackend backend : active) {
            try {
                distance = Math.min(distance, backend.nearClipDistanceBlocks(minecraft.getFrameTime()));
            } catch (final Throwable t) {
                disable(backend, t);
                return Float.POSITIVE_INFINITY;
            }
        }
        return distance;
    }

    private static boolean loggedNoLodMod;

    public static boolean isDepthAvailableThisFrame() {
        final LodRenderBackend[] active = backends();
        if (active.length == 0) {
            if (!loggedNoLodMod) {
                loggedNoLodMod = true;
                logOcclusionState(false);
            }
            return false;
        }
        if (ShipRenderViews.isNestedView() || ShipRenderConfig.shaderPackActive()) {
            return false;
        }
        if (depthFrame != frame) {
            depthFrame = frame;
            depthAvailable = depthThisFrame(DEPTH);
            logOcclusionState(depthAvailable);
        }
        return depthAvailable;
    }

    public static LodDepth currentDepth() {
        return DEPTH;
    }

    public static void bindDepthTextureOnly() {
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + DEPTH_TEXTURE_UNIT);
        GlStateManager._bindTexture(DEPTH.textureId);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        depthBound = true;
    }

    private static boolean depthThisFrame(final LodDepth out) {
        for (final LodRenderBackend backend : backends()) {
            try {
                if (backend.depthForThisFrame(out)) return true;
            } catch (final Throwable t) {
                disable(backend, t);
                return false;
            }
        }
        return false;
    }

    public static final class ShipLodFade {
        private int nearLocation;
        private int farLocation = -1;
        private float near;
        private float far;
        private boolean checked;

        public void apply(final int program, final float shipDistance) {
            if (checked || shipDistance <= 0.0f || !Float.isFinite(shipDistance)) return;
            checked = true;
            nearLocation = GL20.glGetUniformLocation(program, "dhNearPlane");
            if (nearLocation < 0) return;
            final int location = GL20.glGetUniformLocation(program, "far");
            if (location < 0) return;
            near = GL20.glGetUniformf(program, nearLocation);
            far = GL20.glGetUniformf(program, location);
            if (near < 0.0f || !(near < shipDistance && near < far)) return;

            farLocation = location;
            GL20.glUniform1f(nearLocation, shipDistance);
            GL20.glUniform1f(farLocation, shipDistance + (far - near));
        }

        public void restore() {
            if (farLocation >= 0) {
                GL20.glUniform1f(nearLocation, near);
                GL20.glUniform1f(farLocation, far);
                farLocation = -1;
            }
            checked = false;
        }
    }

    public static final class ShipShaderUniforms {
        private final int occlusion;
        private final int depth;
        private final int viewport;
        private final int depthParams;
        private final int emptyDepth;

        private ShipShaderUniforms(final int programId) {
            occlusion = GL20.glGetUniformLocation(programId, "u_VsLodOcclusion");
            depth = GL20.glGetUniformLocation(programId, "u_VsLodDepth");
            viewport = GL20.glGetUniformLocation(programId, "u_VsLodViewport");
            depthParams = GL20.glGetUniformLocation(programId, "u_VsLodDepthParams");
            emptyDepth = GL20.glGetUniformLocation(programId, "u_VsLodEmptyDepth");
        }

        public static ShipShaderUniforms lookup(final int programId) {
            return new ShipShaderUniforms(programId);
        }

        public boolean isSupported() {
            return occlusion >= 0;
        }
    }

    /**
     * Set the LOD uniforms of a ship shader. Call after {@code ShaderInstance.apply()}, with the program
     * bound. Ships are only tested against LOD depth when a LOD mod drew terrain this frame.
     */
    public static void bindShipShader(final ShipShaderUniforms uniforms) {
        if (!uniforms.isSupported()) {
            return;
        }
        final boolean occlude = isDepthAvailableThisFrame();
        GL20.glUniform1i(uniforms.occlusion, occlude ? 1 : 0);
        if (uniforms.depth >= 0) GL20.glUniform1i(uniforms.depth, DEPTH_TEXTURE_UNIT);
        if (!occlude) {
            return;
        }
        bindDepthTextureOnly();

        final RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        if (uniforms.viewport >= 0) GL20.glUniform2f(uniforms.viewport, target.width, target.height);
        if (uniforms.depthParams >= 0) {
            GL20.glUniform4f(uniforms.depthParams, DEPTH.projectionA, DEPTH.projectionB, DEPTH.ndcScale, DEPTH.ndcBias);
        }
        if (uniforms.emptyDepth >= 0) GL20.glUniform1f(uniforms.emptyDepth, DEPTH.emptyDepth);
    }

    /** Disable LOD depth occlusion on the currently bound shader program. */
    public static void disableShipShader(final ShipShaderUniforms uniforms) {
        if (uniforms.occlusion >= 0) GL20.glUniform1i(uniforms.occlusion, 0);
        if (uniforms.depth >= 0) GL20.glUniform1i(uniforms.depth, DEPTH_TEXTURE_UNIT);
    }

    private static String loggedOcclusionState = "";
    private static int occlusionLogCount;

    /** Log when ships start or stop being tested against LOD depth, with the reason, once per change. */
    private static void logOcclusionState(final boolean occlude) {
        if (occlusionLogCount >= 20) {
            return;
        }
        final String state;
        if (occlude) {
            state = String.format(Locale.ROOT,
                "on: depth texture %d, A=%.5f B=%.5f, ndc=depth*%.0f%+.0f, empty depth %.1f",
                DEPTH.textureId, DEPTH.projectionA, DEPTH.projectionB, DEPTH.ndcScale, DEPTH.ndcBias,
                DEPTH.emptyDepth);
        } else {
            final StringBuilder reasons = new StringBuilder();
            for (final LodRenderBackend backend : backends()) {
                final String reason = backend.lastFailureReason();
                if (!reason.isEmpty()) {
                    if (reasons.length() > 0) reasons.append(", ");
                    reasons.append(reason);
                }
            }
            state = "off: " + (reasons.length() == 0 ? "no LOD mod" : reasons);
        }
        if (!state.equals(loggedOcclusionState)) {
            loggedOcclusionState = state;
            occlusionLogCount++;
            LOGGER.info("Ship LOD occlusion {}", state);
        }
    }

    /** Unbind the LOD depth after the ships are drawn, so it is never bound while the LOD mod writes to it. */
    public static void unbindShipShader() {
        if (!depthBound) return;
        depthBound = false;
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + DEPTH_TEXTURE_UNIT);
        GlStateManager._bindTexture(0);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
    }

    /**
     * Fit the ship fog to how far ships are drawn. Vanilla fog ends at the vanilla render distance and would hide
     * every ship beyond it.
     * <ul>
     *     <li>While a LOD mod is active, ships use the LOD fog, like the LOD terrain around them.</li>
     *     <li>When the ship render distance reaches past the fog (a ship render distance set beyond the terrain),
     *     the fog is stretched to end there, so the furthest ships fade in at the edge instead of vanishing.</li>
     * </ul>
     *
     * @param fog {@code fog[0]} fog start and {@code fog[1]} fog end, in blocks; changed in place
     */
    public static void adjustShipFog(final float[] fog) {
        if (!isTerrainFog()) return;
        final int blocks = renderDistanceBlocks();
        final LodRenderBackend backend = distanceBackend;
        if (blocks > 0 && backend != null) {
            boolean lodFog;
            try {
                lodFog = backend.fogFractions(FOG);
            } catch (final Throwable t) {
                disable(backend, t);
                lodFog = false;
            }
            if (lodFog) {
                fog[0] = blocks * FOG[0];
                fog[1] = blocks * FOG[1];
            } else {
                fog[0] = Math.max(fog[0], blocks * 4.0f);
                fog[1] = Math.max(fog[1], blocks * 4.0f + 1.0f);
            }
        }
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips()) return;
        final float shipBlocks = DistantShips.viewDistanceBlocks(Minecraft.getInstance());
        if (fog[1] > 0.0f && shipBlocks > fog[1]) {
            fog[0] *= shipBlocks / fog[1];
            fog[1] = shipBlocks;
        }
    }

    /** False under water, in lava or powder snow, with blindness or darkness, and in foggy places like the Nether. */
    private static boolean isTerrainFog() {
        final Minecraft minecraft = Minecraft.getInstance();
        final ClientLevel level = ShipRenderViews.getRenderLevel();
        if (level == null) return false;
        final ShipRenderView current = ShipRenderViews.getCurrent();
        final Camera camera = current != null ? current.getCamera() : minecraft.gameRenderer.getMainCamera();
        if (camera.getFluidInCamera() != FogType.NONE) return false;
        if (camera.getEntity() instanceof final LivingEntity living
            && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS))) {
            return false;
        }
        final Vec3 position = camera.getPosition();
        return !level.effects().isFoggyAt(Mth.floor(position.x), Mth.floor(position.z))
            && !minecraft.gui.getBossOverlay().shouldCreateWorldFog();
    }
}
