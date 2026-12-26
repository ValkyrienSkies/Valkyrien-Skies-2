package org.valkyrienskies.mod.compat.lod;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthRange;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.interfaces.config.client.IDhApiFarFogConfig;
import com.seibel.distanthorizons.api.interfaces.config.client.IDhApiFogConfig;
import com.seibel.distanthorizons.api.interfaces.config.client.IDhApiGraphicsConfig;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiAfterDhInitEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;

/**
 * Distant Horizons. DH draws its LODs into its own framebuffer before Minecraft draws terrain (Forge: at the start of
 * the solid layer; Fabric: after world render setup), so its depth texture is complete when ships are drawn.
 */
final class DhLodBackend implements LodRenderBackend {

    private final LodDepth projection = new LodDepth();
    private final DhApiBeforeRenderEvent beforeListener;
    private DhApiAfterDhInitEvent initListener;
    private boolean projectionValid;
    private long renderedFrame = Long.MIN_VALUE;

    DhLodBackend() {
        beforeListener = new DhApiBeforeRenderEvent() {
            @Override
            public void beforeRender(final DhApiCancelableEventParam<DhApiRenderParam> event) {
                final DhApiRenderParam param = event == null ? null : event.value;
                final DhApiMat4f matrix = param == null ? null : param.dhProjectionMatrix;
                projectionValid = matrix != null && projection.setProjection(matrix.m22, matrix.m23, matrix.m32);
                if (event != null && !event.isEventCanceled()) {
                    renderedFrame = LodCompat.currentFrame();
                }
            }
        };
        final DhApiResult<Void> before = DhApiEventRegister.on(DhApiBeforeRenderEvent.class, beforeListener);
        if (before == null || !before.success) {
            throw new IllegalStateException("Distant Horizons refused the render event listener: "
                + (before == null ? "null" : before.message));
        }
        if (DhApi.Delayed.configs != null) {
            listenForDistanceChanges(DhApi.Delayed.configs);
        } else {
            initListener = new DhApiAfterDhInitEvent() {
                @Override
                public void afterDistantHorizonsInit(final DhApiEventParam<Void> event) {
                    listenForDistanceChanges(DhApi.Delayed.configs);
                }
            };
            DhApiEventRegister.on(DhApiAfterDhInitEvent.class, initListener);
        }
    }

    /** Report DH render distance changes, so the server is told the new view distance. */
    private static void listenForDistanceChanges(final IDhApiConfig configs) {
        final IDhApiGraphicsConfig graphics = configs.graphics();
        graphics.chunkRenderDistance().addChangeListener(value -> LodCompat.onRenderDistanceChanged());
        graphics.renderingEnabled().addChangeListener(value -> LodCompat.onRenderDistanceChanged());
        LodCompat.onRenderDistanceChanged();
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void close() {
        try {
            DhApiEventRegister.off(DhApiBeforeRenderEvent.class, (Class) beforeListener.getClass());
            if (initListener != null) {
                DhApiEventRegister.off(DhApiAfterDhInitEvent.class, (Class) initListener.getClass());
            }
        } catch (final Throwable ignored) {
        }
    }

    @Override
    public String name() {
        return "Distant Horizons";
    }

    @Override
    public int renderDistanceBlocks() {
        final IDhApiConfig configs = DhApi.Delayed.configs;
        if (configs == null) {
            return 0;
        }
        final IDhApiGraphicsConfig graphics = configs.graphics();
        if (!Boolean.TRUE.equals(graphics.renderingEnabled().getValue())) {
            return 0;
        }
        final Integer chunks = graphics.chunkRenderDistance().getValue();
        return chunks == null ? 0 : chunks * 16;
    }

    private String lastFailure = "";

    @Override
    public String lastFailureReason() {
        return lastFailure;
    }

    @Override
    public boolean depthForThisFrame(final LodDepth out) {
        if (renderedFrame != LodCompat.currentFrame()) {
            lastFailure = "DH did not render this frame";
            return false;
        }
        if (!projectionValid) {
            lastFailure = "DH projection matrix is not a perspective projection";
            return false;
        }
        final IDhApiRenderProxy proxy = DhApi.Delayed.renderProxy;
        if (proxy == null) {
            lastFailure = "DH render proxy not ready";
            return false;
        }
        final DhApiResult<Integer> texture = proxy.getDhDepthTextureGlId();
        if (texture == null || !texture.success || texture.payload == null || texture.payload <= 0) {
            lastFailure = "no DH depth texture: " + (texture == null ? "null" : texture.message);
            return false;
        }
        final EDhApiDepthRange depthRange;
        final EDhApiDepthDirection direction;
        try {
            depthRange = proxy.getDepthRange();
            direction = proxy.getDepthDirection();
        } catch (final IllegalStateException e) {
            lastFailure = "DH renderer not ready";
            return false;
        }
        lastFailure = "";
        out.textureId = texture.payload;
        out.projectionA = projection.projectionA;
        out.projectionB = projection.projectionB;
        if (depthRange == EDhApiDepthRange.ZERO_TO_POS_ONE) {
            out.ndcScale = 1.0f;
            out.ndcBias = 0.0f;
        } else {
            out.ndcScale = 2.0f;
            out.ndcBias = -1.0f;
        }
        out.emptyDepth = direction == null ? 1.0f : direction.farDepth;
        return true;
    }

    /**
     * DH's "vanilla fade" pass replaces every Minecraft pixel beyond {@code (near clip + 16) * 1.5} blocks with the
     * LOD color behind it, fully from {@code * 1.9}. It runs after the opaque layers and again after the
     * translucent ones. The fade mode is not in DH's API, so assume it is on whenever DH drew this frame.
     */
    @Override
    public float overpaintDistanceBlocks(final float partialTick) {
        final float nearClip = nearClipDistanceBlocks(partialTick);
        return Float.isFinite(nearClip) ? (nearClip + 16.0f) * 1.5f : Float.POSITIVE_INFINITY;
    }

    @Override
    public float nearClipDistanceBlocks(final float partialTick) {
        if (renderedFrame != LodCompat.currentFrame()) {
            return Float.POSITIVE_INFINITY;
        }
        final IDhApiRenderProxy proxy = DhApi.Delayed.renderProxy;
        if (proxy == null) {
            return Float.POSITIVE_INFINITY;
        }
        return proxy.getNearClipPlaneDistanceInBlocks(partialTick);
    }

    @Override
    public boolean fogFractions(final float[] out) {
        final IDhApiConfig configs = DhApi.Delayed.configs;
        if (configs == null) {
            return false;
        }
        final IDhApiFogConfig fog = configs.graphics().fog();
        if (!Boolean.TRUE.equals(fog.enableDhFog().getValue())) {
            return false;
        }
        final IDhApiFarFogConfig farFog = fog.farFog();
        final Float start = farFog.farFogStartDistance().getValue();
        final Float end = farFog.farFogEndDistance().getValue();
        if (start == null || end == null) {
            return false;
        }
        out[0] = Math.max(0.0f, start);
        out[1] = Math.max(out[0] + 0.001f, end);
        return true;
    }
}
