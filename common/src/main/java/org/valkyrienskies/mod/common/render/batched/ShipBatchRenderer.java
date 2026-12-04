package org.valkyrienskies.mod.common.render.batched;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBdc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.api.render.ShipRenderView;
import org.valkyrienskies.mod.api.render.ShipGeometryMask;
import org.valkyrienskies.mod.client.render.ShipMaskTerrain;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.VSRenderTypes;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.light.ShipShadowRenderer;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.light.ShipShadowRenderer;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.lod.LodDepth;
import org.valkyrienskies.mod.compat.lod.LodOcclusionTest;
import org.valkyrienskies.mod.compat.sodium.light.VsShipEmitterList;

public final class ShipBatchRenderer {

    public static final ShipBatchRenderer INSTANCE = new ShipBatchRenderer();

    private Long2ObjectMap<ShipRenderObject> ships = new Long2ObjectOpenHashMap<>();
    private final IdentityHashMap<ClientLevel, Long2ObjectMap<ShipRenderObject>> inactiveLevels = new IdentityHashMap<>();
    private final ShipSectionCompiler compiler = new ShipSectionCompiler();
    private final LongOpenHashSet presentScratch = new LongOpenHashSet();
    /** Loaded ships first, then distant ships. Rebuilt every frame. */
    private final ArrayList<BatchedShipDrawable> drawOrder = new ArrayList<>();

    private final ArrayList<ShipFrameData> frameData = new ArrayList<>();
    private final ArrayList<ShipFrameData> translucentShips = new ArrayList<>();
    private boolean hasPieces;
    private int preparedFrameToken = -1;
    private ShipRenderView preparedView;
    private Frustum preparedFrustum;
    private final Matrix4f preparedCameraMatrix = new Matrix4f();
    private double preparedCameraX, preparedCameraY, preparedCameraZ;
    private int currentFrameToken = 0;
    private long lastLightPopulationGameTime = Long.MIN_VALUE;

    private final ShipBatchedShaderCache shaderCache = new ShipBatchedShaderCache();
    private final ShipTransformStorage fallbackTransformStorage = new ShipTransformStorage();
    private boolean fallbackTransformsUploaded = false;
    private static final int SHIP_TRANSFORMS_TEXTURE_UNIT = 4;

    private AnimatedSpriteIndex animatedSpriteIndex;

    private final Matrix4d localToCameraRelScratch = new Matrix4d();
    private final Matrix4d modelViewScratch = new Matrix4d();
    private final Matrix4f clipMatrixScratch = new Matrix4f();
    private final Vector3d cameraInShip = new Vector3d();
    private final float[] shipFog = new float[2];
    private ClientLevel currentLevel;

    // Prepared frame state.
    private double preparedCamX, preparedCamY, preparedCamZ;
    private boolean hasDeferredShips;
    private int deferredDrawnFrameToken = -1;
    private int activeLayerMask = 0;
    private int deferredActiveLayerMask = 0;
    private boolean frameDynamicLight;
    private boolean frameShipLight;
    private boolean frameAnyGlow;
    private boolean frameAnyLod;
    private int frameEmitterCount;
    private float frameShadeStrength;

    private FloatBuffer matrixUploadBuf = MemoryUtil.memAllocFloat(16);
    private IntBuffer multiCounts = MemoryUtil.memAllocInt(128);
    private PointerBuffer multiOffsets = MemoryUtil.memAllocPointer(128);
    private IntBuffer multiBaseVertices = MemoryUtil.memAllocInt(128);
    private int multiCapacity = 128;

    private static final int MAX_SHIP_REMESH_PER_FRAME = 2;

    private static final class ShipFrameData {
        final Matrix4f modelView = new Matrix4f();
        final Matrix4f localToCameraRel = new Matrix4f();
        final FrustumIntersection shipFrustum = new FrustumIntersection();
        double camShipX, camShipY, camShipZ;
        float camRelRefX, camRelRefY, camRelRefZ;
        boolean positiveScale;
        boolean visible;
        // Reaches past the distance where a LOD mod paints over Minecraft's image: drawn by drawDeferredShips.
        boolean deferred;
        int featureMask;
        int visibleLayerMask;
        // ChunkOffset for the arena buffers: ship reference R minus the camera in ship space.
        float mergedOffsetX, mergedOffsetY, mergedOffsetZ;

        final ArrayList<ShipMesh.SectionRecord> visibleSections = new ArrayList<>();
        float[] visibleSectionDistSq = new float[16];
        int[] sortedOrderIndices = new int[16];

        int fallbackTransformIndex = -1;

        void clearVisibleSections() {
            visibleSections.clear();
            visibleLayerMask = 0;
        }

        void addVisibleSection(final ShipMesh.SectionRecord sec, final float distSq) {
            final int idx = visibleSections.size();
            if (idx >= visibleSectionDistSq.length) {
                final int newLen = visibleSectionDistSq.length * 2;
                visibleSectionDistSq = Arrays.copyOf(visibleSectionDistSq, newLen);
                sortedOrderIndices = Arrays.copyOf(sortedOrderIndices, newLen);
            }
            visibleSections.add(sec);
            visibleSectionDistSq[idx] = distSq;
            sortedOrderIndices[idx] = idx;
            visibleLayerMask |= sec.layerMask;
        }

        void sortVisibleSectionsFrontToBack() {
            ShipSectionSort.sortIndices(visibleSections.size(), visibleSectionDistSq, sortedOrderIndices);
        }
    }

    private ShipBatchRenderer() {
    }

    public void setAnimatedSpriteIndex(final TextureAtlas atlas, final List<TextureAtlasSprite> animatedSprites) {
        if (animatedSpriteIndex == null) {
            animatedSpriteIndex = new AnimatedSpriteIndex();
        }
        animatedSpriteIndex.rebuildIfNeeded(atlas, animatedSprites);
    }

    public void markVisibleAnimatedSprites(final Consumer<TextureAtlasSprite> marker) {
        if (preparedFrameToken != currentFrameToken) {
            return;
        }
        for (int shipIdx = 0; shipIdx < frameData.size(); shipIdx++) {
            final ShipFrameData data = frameData.get(shipIdx);
            if (!data.visible) {
                continue;
            }
            final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
            for (int i = 0; i < visible.size(); i++) {
                final TextureAtlasSprite[] sprites = visible.get(i).animatedSprites;
                if (sprites == null) {
                    continue;
                }
                for (int s = 0; s < sprites.length; s++) {
                    marker.accept(sprites[s]);
                }
            }
        }
    }

    public void markSectionDirty(final long shipId, final int sx, final int sy, final int sz) {
        final ShipRenderObject renderObject;
        synchronized (ships) {
            renderObject = ships.get(shipId);
        }
        if (renderObject != null) {
            renderObject.markSectionDirty(sx, sy, sz);
        }
    }

    public void markSectionLightDirty(final long shipId, final int sx, final int sy, final int sz) {
        synchronized (inactiveLevels) {
            final ShipRenderObject renderObject = ships.get(shipId);
            if (renderObject != null) renderObject.markSectionLightDirty(sx, sy, sz);
            for (final var meshes : inactiveLevels.values()) {
                final ShipRenderObject inactive = meshes.get(shipId);
                if (inactive != null) inactive.markSectionLightDirty(sx, sy, sz);
            }
        }
    }

    public void onShipUnload(final long shipId) {
        final ShipRenderObject removed;
        synchronized (inactiveLevels) {
            removed = ships.remove(shipId);
            for (final var meshes : inactiveLevels.values()) {
                final ShipRenderObject inactive = meshes.remove(shipId);
                if (inactive != null) inactive.close();
            }
        }
        if (removed != null) {
            drawOrder.remove(removed);
            preparedFrameToken = -1;
            removed.close();
        }
    }

    public boolean hasRenderableShips() {
        return !drawOrder.isEmpty();
    }

    public void beginFrame(final ClientLevel level) {
        RenderSystem.assertOnRenderThread();
        currentFrameToken++;
        if (level == null) {
            freeAll();
            return;
        }
        if (currentLevel != level) {
            synchronized (inactiveLevels) {
                if (currentLevel != null) inactiveLevels.put(currentLevel, ships);
                final var next = inactiveLevels.remove(level);
                ships = next == null ? new Long2ObjectOpenHashMap<>() : next;
                lastLightPopulationGameTime = Long.MIN_VALUE;
                currentLevel = level;
            }
        }

        final long gameTime = level.getGameTime();
        if (gameTime != lastLightPopulationGameTime) {
            lastLightPopulationGameTime = gameTime;
            VsDynamicLight.populateWorldLightForBatched(level);
        }
        final BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
        presentScratch.clear();

        int reMeshBudget = MAX_SHIP_REMESH_PER_FRAME;
        final String dimension = VSGameUtilsKt.getDimensionId(level);
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension())
                || !usesMesh(level, ship)) {
                continue;
            }
            presentScratch.add(ship.getId());
            ShipRenderObject renderObject;
            synchronized (inactiveLevels) {
                renderObject = ships.get(ship.getId());
                if (renderObject == null) {
                    renderObject = new ShipRenderObject(ship);
                    ships.put(ship.getId(), renderObject);
                }
            }
            if (renderObject.ensureCompiled(level, dispatcher, compiler, animatedSpriteIndex, reMeshBudget > 0)) {
                reMeshBudget--;
            }
        }

        synchronized (inactiveLevels) {
            if (ships.size() != presentScratch.size()) {
                final var it = ships.long2ObjectEntrySet().iterator();
                while (it.hasNext()) {
                    final var entry = it.next();
                    if (!presentScratch.contains(entry.getLongKey())) {
                        entry.getValue().close();
                        it.remove();
                    }
                }
            }
            drawOrder.clear();
            for (final ShipRenderObject ship : ships.values()) {
                drawOrder.add(ship);
            }
        }
        DistantShips.collect(level, dispatcher, compiler, animatedSpriteIndex, ships, drawOrder);
    }

    public void drawLayer(final RenderType renderType, final PoseStack poseStack,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final Frustum frustum) {

        final int layerIndex = ShipSectionMesh.layerIndex(renderType);
        if (layerIndex < 0 || drawOrder.isEmpty()) {
            return;
        }
        RenderSystem.assertOnRenderThread();

        prepareFrameData(poseStack, camX, camY, camZ, projectionMatrix, frustum);
        drawPreparedLayer(renderType, layerIndex, camX, camY, camZ, projectionMatrix, false);
    }

    public void drawDeferredShips(final Matrix4f projectionMatrix) {
        if (!hasDeferredShips || preparedFrameToken != currentFrameToken
            || deferredDrawnFrameToken == currentFrameToken || drawOrder.isEmpty()) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        deferredDrawnFrameToken = currentFrameToken;
        for (final RenderType layer : ShipSectionMesh.CHUNK_LAYERS) {
            drawPreparedLayer(layer, ShipSectionMesh.layerIndex(layer), preparedCamX, preparedCamY, preparedCamZ,
                projectionMatrix, true);
        }
    }

    private void drawPreparedLayer(final RenderType renderType, final int layerIndex,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final boolean deferredPass) {

        final int layerBit = 1 << layerIndex;
        final int activeMask = deferredPass ? deferredActiveLayerMask : activeLayerMask;
        if ((activeMask & layerBit) == 0) {
            return;
        }

        // Tripwire (index 4) and failed compiles fall back to Mojang's ShaderInstance.
        if (ShipBatchedShaderCache.shaderNamesForLayer(layerIndex) == null) {
            drawPreparedLayerFallback(renderType, layerIndex, camX, camY, camZ, projectionMatrix, deferredPass);
            return;
        }
        for (int shipIdx = 0; shipIdx < frameData.size(); shipIdx++) {
            final ShipFrameData data = frameData.get(shipIdx);
            if (!data.visible || data.deferred != deferredPass || (data.visibleLayerMask & layerBit) == 0) {
                continue;
            }
            if (shaderCache.get(layerIndex, data.featureMask) == null) {
                drawPreparedLayerFallback(renderType, layerIndex, camX, camY, camZ, projectionMatrix, deferredPass);
                return;
            }
        }

        renderType.setupRenderState();

        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GlStateManager._bindTexture(RenderSystem.getShaderTexture(0));
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + 2);
        GlStateManager._bindTexture(RenderSystem.getShaderTexture(2));
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);

        if (frameDynamicLight) {
            VsDynamicLight.getLightStorage().bind(
                VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        }
        if (frameShipLight && frameAnyGlow) {
            VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        }
        if (frameAnyLod) {
            LodCompat.bindDepthTextureOnly();
        }

        shipFog[0] = RenderSystem.getShaderFogStart();
        shipFog[1] = RenderSystem.getShaderFogEnd();
        LodCompat.adjustShipFog(shipFog);
        final float[] fogColor = RenderSystem.getShaderFogColor();
        final int fogShape = RenderSystem.getShaderFogShape().getIndex();
        final float[] colorMod = RenderSystem.getShaderColor();
        final int originX = (int) Math.floor(camX);
        final int originY = (int) Math.floor(camY);
        final int originZ = (int) Math.floor(camZ);
        final RenderTarget viewport = frameAnyLod ? Minecraft.getInstance().getMainRenderTarget() : null;
        final LodDepth lodDepth = frameAnyLod ? LodCompat.currentDepth() : null;

        final boolean sorted = ShipSectionMesh.isSorted(layerIndex);
        ShipBatchedShaderCache.CompiledProgram activeProg = null;
        int activeFeatureMask = -1;

        for (int shipIdx = 0; shipIdx < frameData.size(); shipIdx++) {
            final ShipFrameData data = frameData.get(shipIdx);
            if (!data.visible || data.deferred != deferredPass || (data.visibleLayerMask & layerBit) == 0) {
                continue;
            }
            final ShipMesh mesh = drawOrder.get(shipIdx).getMesh();
            if (mesh == null) {
                continue;
            }

            final ShipBatchedShaderCache.CompiledProgram prog = shaderCache.get(layerIndex, data.featureMask);
            if (prog == null) {
                continue;
            }
            if (prog != activeProg) {
                activeProg = prog;
                activeFeatureMask = data.featureMask;
                GlStateManager._glUseProgram(prog.programId);

                if (prog.uProjMat >= 0) {
                    uploadMatrix4f(prog.uProjMat, projectionMatrix);
                }
                if (prog.uColorModulator >= 0) {
                    GL20.glUniform4f(prog.uColorModulator, colorMod[0], colorMod[1], colorMod[2], colorMod[3]);
                }
                if (prog.uFogStart >= 0) GL20.glUniform1f(prog.uFogStart, shipFog[0]);
                if (prog.uFogEnd >= 0) GL20.glUniform1f(prog.uFogEnd, shipFog[1]);
                if (prog.uFogColor >= 0) GL20.glUniform4f(prog.uFogColor, fogColor[0], fogColor[1], fogColor[2], fogColor[3]);
                if (prog.uFogShape >= 0) GL20.glUniform1i(prog.uFogShape, fogShape);

                if (prog.uRenderOrigin >= 0) {
                    GL20.glUniform3i(prog.uRenderOrigin, originX, originY, originZ);
                }
                if (prog.uShipEmitterCount >= 0) {
                    GL20.glUniform1i(prog.uShipEmitterCount, frameShipLight ? frameEmitterCount : 0);
                }
                if (prog.uShipShadeStrength >= 0) {
                    GL20.glUniform1f(prog.uShipShadeStrength, frameShadeStrength);
                }
                if ((activeFeatureMask & ShipBatchedShaderCache.FEAT_SHIP_SHADOWS) != 0) {
                    ShipShadowRenderer.bindCachedOnUnitZero(
                        prog.uShipShadowStrength, -1,
                        prog.uShipShadowSoftness, prog.uShipShadowBlurGrowth,
                        prog.uShipShadowMap, prog.uShipShadowCompare, prog.uShipShadowMapEnabled,
                        prog.uShipShadowOrigin, prog.uShipShadowHeight, prog.uShipShadowCascades);
                }
                if ((activeFeatureMask & ShipBatchedShaderCache.FEAT_LOD_OCCLUSION) != 0 && lodDepth != null) {
                    if (prog.uLodOcclusion >= 0) GL20.glUniform1i(prog.uLodOcclusion, 1);
                    if (prog.uLodViewport >= 0 && viewport != null) {
                        GL20.glUniform2f(prog.uLodViewport, viewport.width, viewport.height);
                    }
                    if (prog.uLodDepthParams >= 0) {
                        GL20.glUniform4f(prog.uLodDepthParams, lodDepth.projectionA, lodDepth.projectionB,
                            lodDepth.ndcScale, lodDepth.ndcBias);
                    }
                    if (prog.uLodEmptyDepth >= 0) GL20.glUniform1f(prog.uLodEmptyDepth, lodDepth.emptyDepth);
                }
            }

            if (prog.uModelViewMat >= 0) {
                uploadMatrix4f(prog.uModelViewMat, data.modelView);
            }
            if (prog.uLocalToCameraRel >= 0) {
                uploadMatrix4f(prog.uLocalToCameraRel, data.localToCameraRel);
            }

            if (sorted) {
                final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
                final int[] order = data.sortedOrderIndices;
                for (int i = visible.size() - 1; i >= 0; i--) {
                    final ShipMesh.SectionRecord sec = visible.get(order[i]);
                    if (sec.sortedMesh == null) {
                        continue;
                    }
                    final VertexBuffer buffer = sec.sortedMesh.getBuffer(layerIndex);
                    if (buffer == null) {
                        continue;
                    }
                    if (prog.uChunkOffset >= 0) {
                        GL20.glUniform3f(prog.uChunkOffset,
                            (float) (sec.originX - data.camShipX),
                            (float) (sec.originY - data.camShipY),
                            (float) (sec.originZ - data.camShipZ));
                    }
                    buffer.bind();
                    buffer.draw();
                }
            } else {
                final ShipLayerArena arena = mesh.arenas[layerIndex];
                if (arena == null || arena.isEmpty()) {
                    continue;
                }
                final int drawCount = buildVisibleArenaDraws(data, layerIndex);
                if (drawCount <= 0) {
                    continue;
                }
                if (prog.uChunkOffset >= 0) {
                    GL20.glUniform3f(prog.uChunkOffset, data.mergedOffsetX, data.mergedOffsetY, data.mergedOffsetZ);
                }
                arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, drawCount);
            }
        }

        GlStateManager._glUseProgram(0);
        LodCompat.unbindShipShader();
        VertexBuffer.unbind();
        renderType.clearRenderState();
    }

    private int buildVisibleArenaDraws(final ShipFrameData data, final int layerIndex) {
        final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
        final int[] order = data.sortedOrderIndices;
        final int count = visible.size();
        int drawCount = 0;
        for (int i = 0; i < count; i++) {
            final ShipMesh.SectionRecord sec = visible.get(order[i]);
            final ShipLayerArena.Slice slice = sec.slices[layerIndex];
            if (slice == null) {
                continue;
            }
            final int bucketMask = QuadBucketer.visibleBucketMask(
                data.camRelRefX, data.camRelRefY, data.camRelRefZ, data.positiveScale,
                slice.negXMax, slice.posXMin,
                slice.negYMax, slice.posYMin,
                slice.negZMax, slice.posZMin);
            int quadCursor = slice.firstQuad;
            int runStart = -1;
            int runQuads = 0;
            for (int b = 0; b < QuadBucketer.BUCKET_COUNT; b++) {
                final int bQuads = slice.bucketCounts[b];
                if ((bucketMask & (1 << b)) != 0 && bQuads > 0) {
                    if (runStart < 0) {
                        runStart = quadCursor;
                    }
                    runQuads += bQuads;
                } else if (runQuads > 0) {
                    drawCount = appendMultiRun(runStart, runQuads, drawCount);
                    runStart = -1;
                    runQuads = 0;
                }
                quadCursor += bQuads;
            }
            if (runQuads > 0) {
                drawCount = appendMultiRun(runStart, runQuads, drawCount);
            }
        }
        return drawCount;
    }

    private int appendMultiRun(final int startQuad, final int totalQuads, int drawCount) {
        int remaining = totalQuads;
        int curQuad = startQuad;
        while (remaining > 0) {
            final int chunk = Math.min(remaining, ShipLayerArena.MAX_SHORT_QUADS);
            ensureMultiCapacity(drawCount + 1);
            multiCounts.put(drawCount, chunk * ShipLayerArena.INDICES_PER_QUAD);
            multiOffsets.put(drawCount, 0L);
            multiBaseVertices.put(drawCount, curQuad * 4);
            drawCount++;
            curQuad += chunk;
            remaining -= chunk;
        }
        return drawCount;
    }

    private void ensureMultiCapacity(final int needed) {
        if (needed <= multiCapacity) {
            return;
        }
        final int newCap = Math.max(needed, multiCapacity * 2);
        final IntBuffer newCounts = MemoryUtil.memAllocInt(newCap);
        final PointerBuffer newOffsets = MemoryUtil.memAllocPointer(newCap);
        final IntBuffer newBases = MemoryUtil.memAllocInt(newCap);

        MemoryUtil.memCopy(MemoryUtil.memAddress(multiCounts), MemoryUtil.memAddress(newCounts),
            (long) multiCapacity * Integer.BYTES);
        MemoryUtil.memCopy(MemoryUtil.memAddress(multiOffsets), MemoryUtil.memAddress(newOffsets),
            (long) multiCapacity * PointerBuffer.POINTER_SIZE);
        MemoryUtil.memCopy(MemoryUtil.memAddress(multiBaseVertices), MemoryUtil.memAddress(newBases),
            (long) multiCapacity * Integer.BYTES);

        MemoryUtil.memFree(multiCounts);
        MemoryUtil.memFree(multiOffsets);
        MemoryUtil.memFree(multiBaseVertices);
        multiCounts = newCounts;
        multiOffsets = newOffsets;
        multiBaseVertices = newBases;
        multiCapacity = newCap;
    }

    private void uploadMatrix4f(final int location, final Matrix4f matrix) {
        matrixUploadBuf.clear();
        matrix.get(matrixUploadBuf);
        GL20.glUniformMatrix4fv(location, false, matrixUploadBuf);
    }

    private void drawPreparedLayerFallback(final RenderType renderType, final int layerIndex,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final boolean deferredPass) {

        final boolean splitTripwire = hasPieces && renderType == RenderType.tripwire();
        drawPreparedLayer(renderType, layerIndex, poseStack, projectionMatrix, camX, camY, camZ, splitTripwire, false);
        if (splitTripwire) drawPreparedLayer(renderType, layerIndex, poseStack, projectionMatrix, camX, camY, camZ, true, true);
    }

    private void drawPreparedLayer(RenderType renderType, int layerIndex, PoseStack poseStack, Matrix4f projectionMatrix,
        double camX, double camY, double camZ, boolean separatePieces, boolean piecesOnly) {
        renderType.setupRenderState();

        ShaderInstance shader = VSRenderTypes.Companion.shipBatchedShaderFor(piecesOnly ? RenderType.translucent() : renderType);
        final boolean usingBatchedShader = shader != null;
        if (shader == null) {
            shader = VSRenderTypes.Companion.shipShaderFor(renderType);
        }
        if (shader == null) {
            shader = RenderSystem.getShader();
        }
        if (shader == null) {
            renderType.clearRenderState();
            return;
        }

        if (usingBatchedShader && !fallbackTransformsUploaded) {
            fallbackTransformStorage.beginFrame();
            for (int i = 0; i < frameData.size(); i++) {
                final ShipFrameData data = frameData.get(i);
                if (data.visible) {
                    data.fallbackTransformIndex =
                        fallbackTransformStorage.append(data.modelView, data.localToCameraRel);
                }
            }
            fallbackTransformStorage.upload();
            fallbackTransformsUploaded = true;
        }

        for (int k = 0; k < 12; ++k) {
            shader.setSampler("Sampler" + k, RenderSystem.getShaderTexture(k));
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projectionMatrix);
        }
        if (shader.INVERSE_VIEW_ROTATION_MATRIX != null) {
            shader.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
        }
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
        }
        shipFog[0] = RenderSystem.getShaderFogStart();
        shipFog[1] = RenderSystem.getShaderFogEnd();
        LodCompat.adjustShipFog(shipFog);
        if (shader.FOG_START != null) shader.FOG_START.set(shipFog[0]);
        if (shader.FOG_END != null) shader.FOG_END.set(shipFog[1]);
        if (shader.FOG_COLOR != null) shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        if (shader.FOG_SHAPE != null) shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
        if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
        if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
        RenderSystem.setupShaderLights(shader);
        shader.apply();

        int shipIndexLoc = -1;
        if (usingBatchedShader) {
            final int programId = shader.getId();
            ShipShadowRenderer.bind(programId);
            fallbackTransformStorage.bind(SHIP_TRANSFORMS_TEXTURE_UNIT);
            final int samplerLoc = GL20.glGetUniformLocation(programId, "ShipTransforms");
            if (samplerLoc >= 0) GL20.glUniform1i(samplerLoc, SHIP_TRANSFORMS_TEXTURE_UNIT);
            shipIndexLoc = GL20.glGetUniformLocation(programId, "ShipIndex");

            setFeatureUniform(programId, "u_VsDynamicShipLighting", frameDynamicLight);
            setFeatureUniform(programId, "u_VsShipToWorldLighting", frameShipLight);
            setFeatureUniform(programId, "u_VsBetterShipShading", VSGameConfig.CLIENT.getBetterVanillaShipShading());
            LodCompat.bindShipShader(programId);
            if (frameDynamicLight) {
                VsDynamicLight.getLightStorage().bind(
                    VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
            }
            bindSamplerUniform(programId, "u_VsLightSections", VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT);
            bindSamplerUniform(programId, "u_VsLightLut", VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
            if (frameShipLight) VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
            bindSamplerUniform(programId, "u_VsShipEmitters", VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
            final int emitterCountLoc = GL20.glGetUniformLocation(programId, "u_VsShipEmitterCount");
            if (emitterCountLoc >= 0) {
                GL20.glUniform1i(emitterCountLoc, frameShipLight ? frameEmitterCount : 0);
            }

            final int originX = (int) Math.floor(camX);
            final int originY = (int) Math.floor(camY);
            final int originZ = (int) Math.floor(camZ);
            final int originLoc = GL20.glGetUniformLocation(programId, "u_VsRenderOrigin");
            if (originLoc >= 0) GL20.glUniform3i(originLoc, originX, originY, originZ);
            final int fracLoc = GL20.glGetUniformLocation(programId, "u_VsCameraFrac");
            if (fracLoc >= 0) {
                GL20.glUniform3f(fracLoc, (float) (camX - originX), (float) (camY - originY), (float) (camZ - originZ));
            }
        }

        final Uniform modelViewUniform = shader.MODEL_VIEW_MATRIX;
        final Uniform chunkOffsetUniform = shader.CHUNK_OFFSET;
        final boolean sorted = ShipSectionMesh.isSorted(layerIndex);
        final int layerBit = 1 << layerIndex;

        for (int shipIdx = 0; shipIdx < frameData.size(); shipIdx++) {
            final ShipFrameData data = frameData.get(shipIdx);
            if (!data.visible || data.deferred != deferredPass || (data.visibleLayerMask & layerBit) == 0) {
                continue;
            }
            final ShipMesh mesh = drawOrder.get(shipIdx).getMesh();
            if (mesh == null) {
                continue;
            }
            if (sorted) {
                final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
                final int[] order = data.sortedOrderIndices;
                boolean shipTransformSet = false;
                for (int i = visible.size() - 1; i >= 0; i--) {
                    final ShipMesh.SectionRecord sec = visible.get(order[i]);
                    if (sec.sortedMesh == null) continue;
                    final VertexBuffer buffer = sec.sortedMesh.getBuffer(layerIndex);
                    if (buffer == null) continue;
                    if (!shipTransformSet) {
                        setFallbackShipTransform(data, usingBatchedShader, shipIndexLoc, modelViewUniform);
                        shipTransformSet = true;
                    }
                    if (chunkOffsetUniform != null) {
                        chunkOffsetUniform.set(
                            (float) (sec.originX - data.camShipX),
                            (float) (sec.originY - data.camShipY),
                            (float) (sec.originZ - data.camShipZ));
                        chunkOffsetUniform.upload();
                    }
                    buffer.bind();
                    buffer.draw();
                }
            } else {
                final ShipLayerArena arena = mesh.arenas[layerIndex];
                if (arena == null || arena.isEmpty()) continue;
                final int drawCount = buildVisibleArenaDraws(data, layerIndex);
                if (drawCount <= 0) continue;
                setFallbackShipTransform(data, usingBatchedShader, shipIndexLoc, modelViewUniform);
                if (chunkOffsetUniform != null) {
                    chunkOffsetUniform.set(data.mergedOffsetX, data.mergedOffsetY, data.mergedOffsetZ);
                    chunkOffsetUniform.upload();
                }
                arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, drawCount);
            }
        } finally {
            if (clipRange >= 0) GL20.glUniform2i(clipRange, 0, 0);
            if (materialUniforms != null) materialUniforms.select(null);
            ShipMaterialUniforms.restoreTable(previousTable);
        }

        if (chunkOffsetUniform != null) {
            chunkOffsetUniform.set(0.0f, 0.0f, 0.0f);
        }
        shader.clear();
        LodCompat.unbindShipShader();
        VertexBuffer.unbind();
        renderType.clearRenderState();
    }

    private static void setFallbackShipTransform(final ShipFrameData data, final boolean usingBatchedShader,
        final int shipIndexLoc, final Uniform modelViewUniform) {
        if (usingBatchedShader) {
            if (shipIndexLoc >= 0) {
                GL20.glUniform1i(shipIndexLoc, data.fallbackTransformIndex);
            }
        } else if (modelViewUniform != null) {
            modelViewUniform.set(data.modelView);
            modelViewUniform.upload();
        }
    }

    static void cameraInShip(final ShipTransform transform, final double camX, final double camY,
        final double camZ, final Vector3d camScratch) {
        camScratch.set(camX, camY, camZ).sub(transform.getPosition());
        transform.getRotation().transformInverse(camScratch);
        final Vector3dc scaling = transform.getScaling();
        camScratch.x /= scaling.x();
        camScratch.y /= scaling.y();
        camScratch.z /= scaling.z();
        camScratch.add(transform.getPositionInModel());
    }

    static void bindLighting(final int programId, final double camX, final double camY, final double camZ) {
        ShipShadowRenderer.bind(programId);
        final boolean dynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        final boolean shipLight = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        setFeatureUniform(programId, "u_VsDynamicShipLighting", dynamicLight);
        setFeatureUniform(programId, "u_VsShipToWorldLighting", shipLight);
        setFeatureUniform(programId, "u_VsBetterShipShading", VSGameConfig.CLIENT.getBetterVanillaShipShading());
        if (dynamicLight) {
            VsDynamicLight.getLightStorage().bind(
                VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        }

        bindSamplerUniform(programId, "u_VsLightSections", VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT);
        bindSamplerUniform(programId, "u_VsLightLut", VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        if (shipLight) VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        bindSamplerUniform(programId, "u_VsShipEmitters", VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        final int emitterCountLoc = GL20.glGetUniformLocation(programId, "u_VsShipEmitterCount");
        if (emitterCountLoc >= 0) {
            GL20.glUniform1i(emitterCountLoc, shipLight ? VsDynamicLight.getShipEmitterList().size() : 0);
        }

        final int originX = (int) Math.floor(camX);
        final int originY = (int) Math.floor(camY);
        final int originZ = (int) Math.floor(camZ);
        final int originLoc = GL20.glGetUniformLocation(programId, "u_VsRenderOrigin");
        if (originLoc >= 0) {
            GL20.glUniform3i(originLoc, originX, originY, originZ);
        }
        final int fracLoc = GL20.glGetUniformLocation(programId, "u_VsCameraFrac");
        if (fracLoc >= 0) {
            GL20.glUniform3f(fracLoc,
                (float) (camX - originX), (float) (camY - originY), (float) (camZ - originZ));
        }
    }

    public ShipGeometryMask geometryMask(final ShipMaskTarget target, final ClientShip ship, final ShipRenderView view,
        final ShipMaskTerrain terrain) {
        final ShaderInstance shader = VSRenderTypes.Companion.getShipMaskShader();
        if (shader == null || !ShipRendererKt.getUsesBatchedRenderer(ship)) return null;
        final ShipRenderObject object;
        synchronized (inactiveLevels) {
            final var meshes = currentLevel == view.getLevel() ? ships : inactiveLevels.get(view.getLevel());
            object = meshes == null ? null : meshes.get(ship.getId());
        }
        if (object == null || object.ship != ship || object.isEmpty()) return null;
        return target.render(terrain, ship.getRenderAABB(), () ->
            ShipMaskDraw.draw(shader, terrain, ship, object.getMesh(), ShipRenderViews.materialsFor(ship)));
    }

    private static void bindSamplerUniform(final int programId, final String name, final int unit) {
        final int loc = GL20.glGetUniformLocation(programId, name);
        if (loc >= 0) {
            GL20.glUniform1i(loc, unit);
        }
    }

    private static void setFeatureUniform(final int programId, final String name, final boolean enabled) {
        final int location = GL20.glGetUniformLocation(programId, name);
        if (location >= 0) GL20.glUniform1i(location, enabled ? 1 : 0);
    }

    private void prepareFrameData(final PoseStack levelPoseStack, final double camX, final double camY,
        final double camZ, final Matrix4f projectionMatrix, final Frustum frustum) {
        if (preparedFrameToken == currentFrameToken) {
            return;
        }
        preparedFrameToken = currentFrameToken;
        fallbackTransformsUploaded = false;

        while (frameData.size() < drawOrder.size()) {
            frameData.add(new ShipFrameData());
        }
        while (frameData.size() > drawOrder.size()) {
            frameData.remove(frameData.size() - 1);
        }

        preparedCamX = camX;
        preparedCamY = camY;
        preparedCamZ = camZ;
        hasDeferredShips = false;
        activeLayerMask = 0;
        deferredActiveLayerMask = 0;
        frameAnyGlow = false;
        frameAnyLod = false;

        frameDynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        frameShipLight = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        final boolean shipShadows = ShipShadowRenderer.isActive();
        final boolean betterShading = VSGameConfig.CLIENT.getBetterVanillaShipShading();
        frameShadeStrength = (float) Math.max(0.0, Math.min(1.0, VSGameConfig.CLIENT.getShipShadeStrength()));

        int baseFeatures = 0;
        if (frameDynamicLight) baseFeatures |= ShipBatchedShaderCache.FEAT_DYNAMIC_LIGHT;
        if (shipShadows) baseFeatures |= ShipBatchedShaderCache.FEAT_SHIP_SHADOWS;
        if (betterShading) baseFeatures |= ShipBatchedShaderCache.FEAT_BETTER_SHADING;

        final boolean lodDepthAvailable = VSGameConfig.CLIENT.getDistantShips().getHideShipsBehindLodTerrain()
            && LodCompat.isDepthAvailableThisFrame();
        final float lodNearClip = lodDepthAvailable ? Math.max(0.0f, LodCompat.nearClipDistanceBlocks() - 2.0f) : Float.POSITIVE_INFINITY;
        final double lodNearClipSq = Float.isFinite(lodNearClip) ? (double) lodNearClip * lodNearClip : Double.POSITIVE_INFINITY;

        final VsShipEmitterList emitterList = frameShipLight ? VsDynamicLight.getShipEmitterList() : null;
        frameEmitterCount = emitterList != null ? emitterList.size() : 0;

        final float overpaint = LodCompat.overpaintDistanceBlocks();
        final double overpaintSq = Float.isFinite(overpaint) ? (double) overpaint * overpaint : Double.POSITIVE_INFINITY;
        final LodOcclusionTest lodOcclusion = LodCompat.occlusionTest();
        final Vector3d camScratch = cameraInShip;

        for (int i = 0; i < drawOrder.size(); i++) {
            final BatchedShipDrawable renderObject = drawOrder.get(i);
            final ShipFrameData data = frameData.get(i);
            data.deferred = false;
            data.clearVisibleSections();

            final AABBdc worldAABB = renderObject.renderWorldAABB();
            if ((frustum != null && !frustum.isVisible(VectorConversionsMCKt.toMinecraft(worldAABB)))
                || (lodOcclusion != null && lodOcclusion.isHidden(worldAABB))) {
                data.visible = false;
                continue;
            }

            camScratch.set(camX, camY, camZ).sub(renderObject.renderPosition());
            renderObject.renderRotation().transformInverse(camScratch);
            final Vector3dc scaling = renderObject.renderScaling();
            camScratch.x /= scaling.x();
            camScratch.y /= scaling.y();
            camScratch.z /= scaling.z();
            camScratch.add(renderObject.renderPositionInModel());
            data.camShipX = camScratch.x;
            data.camShipY = camScratch.y;
            data.camShipZ = camScratch.z;
            data.positiveScale = scaling.x() > 0.0 && scaling.y() > 0.0 && scaling.z() > 0.0;

            ShipRenderMatrices.prepare(renderObject.renderShipToWorld(), levelPoseStack.last().pose(),
                camX, camY, camZ, data.camShipX, data.camShipY, data.camShipZ,
                localToCameraRelScratch, modelViewScratch, data.modelView, data.localToCameraRel);

            clipMatrixScratch.set(projectionMatrix).mul(data.modelView);
            data.shipFrustum.set(clipMatrixScratch);

            final ShipMesh mesh = renderObject.getMesh();
            if (renderObject.isEmpty() || mesh == null) {
                // Keep empty-mesh ships visible so block-entity-only ships still render their block entities.
                data.visible = true;
                continue;
            }

            final float offX = (float) (mesh.refX - data.camShipX);
            final float offY = (float) (mesh.refY - data.camShipY);
            final float offZ = (float) (mesh.refZ - data.camShipZ);
            data.mergedOffsetX = offX;
            data.mergedOffsetY = offY;
            data.mergedOffsetZ = offZ;
            data.camRelRefX = -offX;
            data.camRelRefY = -offY;
            data.camRelRefZ = -offZ;

            mesh.ensureBounds();
            if (!data.shipFrustum.testAab(
                mesh.localMinX + offX - 0.5f, mesh.localMinY + offY - 0.5f, mesh.localMinZ + offZ - 0.5f,
                mesh.localMaxX + offX + 0.5f, mesh.localMaxY + offY + 0.5f, mesh.localMaxZ + offZ + 0.5f)) {
                data.visible = false;
                continue;
            }

            final ArrayList<ShipMesh.SectionRecord> sections = mesh.sections;
            final int totalSections = sections.size();
            for (int s = 0; s < totalSections; s++) {
                final ShipMesh.SectionRecord sec = sections.get(s);
                if (!data.shipFrustum.testAab(
                    sec.minX + offX - 0.5f, sec.minY + offY - 0.5f, sec.minZ + offZ - 0.5f,
                    sec.maxX + offX + 0.5f, sec.maxY + offY + 0.5f, sec.maxZ + offZ + 0.5f)) {
                    continue;
                }
                final float dx = sec.centerX - data.camRelRefX;
                final float dy = sec.centerY - data.camRelRefY;
                final float dz = sec.centerZ - data.camRelRefZ;
                data.addVisibleSection(sec, dx * dx + dy * dy + dz * dz);
            }

            if (data.visibleSections.isEmpty()) {
                data.visible = false;
                continue;
            }

            data.visible = true;
            data.sortVisibleSectionsFrontToBack();

            final double farthestSq = overpaintSq != Double.POSITIVE_INFINITY || lodNearClipSq != Double.POSITIVE_INFINITY
                ? VSClientGameUtils.farthestCornerDistanceSq(worldAABB, camX, camY, camZ)
                : 0.0;
            if (overpaintSq != Double.POSITIVE_INFINITY && farthestSq > overpaintSq) {
                data.deferred = true;
                hasDeferredShips = true;
                deferredActiveLayerMask |= data.visibleLayerMask;
            } else {
                activeLayerMask |= data.visibleLayerMask;
            }

            int features = baseFeatures;
            if (frameEmitterCount > 0 && emitterList.intersectsGlobalBounds(worldAABB)) {
                features |= ShipBatchedShaderCache.FEAT_SHIP_GLOW;
                frameAnyGlow = true;
            }
            if (lodDepthAvailable && (data.deferred || farthestSq > lodNearClipSq)) {
                features |= ShipBatchedShaderCache.FEAT_LOD_OCCLUSION;
                frameAnyLod = true;
            }
            data.featureMask = features;
        }
    }

    public void renderBlockEntities(final ClientLevel level, final PoseStack poseStack,
        final MultiBufferSource bufferSource, final Camera camera, final float partialTick) {
        if (currentLevel != null && currentLevel != level && ShipRenderViews.getCurrent() != null) beginFrame(level);
        if (drawOrder.isEmpty()) return;
        RenderSystem.assertOnRenderThread();
        final BlockEntityRenderDispatcher dispatcher =
            Minecraft.getInstance().getBlockEntityRenderDispatcher();
        final Vec3 cam = camera.getPosition();
        final boolean hasFrame = preparedFrameToken == currentFrameToken;

        for (int shipIdx = 0; shipIdx < drawOrder.size(); shipIdx++) {
            if (!(drawOrder.get(shipIdx) instanceof final ShipRenderObject renderObject)) {
                continue;
            }
            final ShipFrameData data = hasFrame && shipIdx < frameData.size() ? frameData.get(shipIdx) : null;
            if (data != null && !data.visible) {
                continue;
            }
            final List<BlockEntity> shipBlockEntities = renderObject.getBlockEntities(level);
            if (shipBlockEntities.isEmpty()) {
                continue;
            }
            final ShipTransform transform = renderObject.ship.getRenderTransform();
            for (int i = 0; i < shipBlockEntities.size(); i++) {
                final BlockEntity blockEntity = shipBlockEntities.get(i);
                if (!pieces.isEmpty()) {
                    ShipPieceBuffers.draw(pieces, blockEntity.getBlockPos(), poseStack, cam, bufferSource,
                        (pose, buffers) -> dispatcher.render(blockEntity, partialTick, pose, buffers));
                    continue;
                }
                final BlockPos pos = blockEntity.getBlockPos();
                if (data != null) {
                    final var renderer = dispatcher.getRenderer(blockEntity);
                    if (renderer == null) {
                        continue;
                    }
                    if (!renderer.shouldRenderOffScreen(blockEntity)) {
                        final float rx = (float) (pos.getX() - data.camShipX);
                        final float ry = (float) (pos.getY() - data.camShipY);
                        final float rz = (float) (pos.getZ() - data.camShipZ);
                        if (!data.shipFrustum.testAab(
                            rx - 2.0f, ry - 2.0f, rz - 2.0f,
                            rx + 3.0f, ry + 3.0f, rz + 3.0f)) {
                            continue;
                        }
                    }
                }
                poseStack.pushPose();
                VSClientGameUtils.transformRenderWithShip(transform, poseStack, pos,
                    cam.x(), cam.y(), cam.z());
                dispatcher.render(blockEntity, partialTick, poseStack, bufferSource);
                poseStack.popPose();
            }
        }
    }

    public void freeAll() {
        NativeShipPieces.release();
        ShipMaskTarget.clearPool();
        freeShipMeshes();
        shaderCache.clear();
        compiler.close();
        ShipLayerArena.deleteSharedIndexBuffer();
        VsDynamicLight.deleteStorages();
    }

    public void releaseLevel(final ClientLevel level) {
        ShipMaskTarget.clearPool();
        synchronized (inactiveLevels) {
            final Long2ObjectMap<ShipRenderObject> meshes;
            if (currentLevel == level) {
                meshes = ships;
                ships = new Long2ObjectOpenHashMap<>();
                drawOrder.clear();
                frameData.clear();
                translucentShips.clear();
                preparedView = null;
                currentLevel = null;
                preparedFrameToken = -1;
            } else {
                meshes = inactiveLevels.remove(level);
            }
            if (meshes != null) meshes.values().forEach(ShipRenderObject::close);
        }
    }

    private void freeShipMeshes() {
        synchronized (inactiveLevels) {
            for (final var meshes : inactiveLevels.values()) meshes.values().forEach(ShipRenderObject::close);
            inactiveLevels.clear();
            for (final ShipRenderObject renderObject : ships.values()) {
                renderObject.close();
            }
            ships.clear();
        }
        drawOrder.clear();
        DistantShips.freeMeshes();
        frameData.clear();
        fallbackTransformStorage.delete();
        preparedFrameToken = -1;
        preparedView = null;
        currentLevel = null;
        lastLightPopulationGameTime = Long.MIN_VALUE;
    }
}
