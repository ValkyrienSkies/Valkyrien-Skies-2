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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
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
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.api.render.ShipGeometryMask;
import org.valkyrienskies.mod.api.render.ShipRenderView;
import org.valkyrienskies.mod.client.render.ShipMaskTerrain;
import org.valkyrienskies.mod.client.render.ShipMaterialStack;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.VSRenderTypes;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.common.render.light.ShipShadowRenderer;
import org.valkyrienskies.mod.common.render.light.ShipShadowUniforms;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.flywheel.FlywheelCompat;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.lod.LodDepth;
import org.valkyrienskies.mod.compat.sodium.light.VsShipEmitterList;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;

public final class ShipBatchRenderer {

    public static final ShipBatchRenderer INSTANCE = new ShipBatchRenderer();

    private Long2ObjectMap<ShipRenderObject> ships = new Long2ObjectOpenHashMap<>();
    private final IdentityHashMap<ClientLevel, Long2ObjectMap<ShipRenderObject>> inactiveLevels = new IdentityHashMap<>();
    private final ShipSectionCompiler compiler = new ShipSectionCompiler();
    private final LongOpenHashSet presentScratch = new LongOpenHashSet();
    private final LongOpenHashSet drawScratch = new LongOpenHashSet();
    /** Loaded ships first, then distant ships. Rebuilt every frame. */
    private final ArrayList<BatchedShipDrawable> drawOrder = new ArrayList<>();

    private final LongOpenHashSet farTerrainShips = new LongOpenHashSet();
    private final LongOpenHashSet nextFarTerrainShips = new LongOpenHashSet();
    /** Pre-build the mesh this far before the hand-over, so the ship is not missing while it compiles. */
    private static final float FAR_TERRAIN_PREPARE_BLOCKS = 48.0f;
    /** Hand the ship back this much closer than the hand-over, so it does not switch back and forth. */
    private static final float FAR_TERRAIN_RETURN_BLOCKS = 16.0f;
    private static final float SHADER_PACK_FAR_TERRAIN_FRACTION = 0.5f;
    private boolean frameShaderPack;
    private final Matrix4f shaderPackModelView = new Matrix4f();
    private final LodCompat.ShipLodFade shaderPackFade = new LodCompat.ShipLodFade();
    private float shaderPackDistance;

    private final ArrayList<ShipFrameData> frameData = new ArrayList<>();
    private final ArrayList<ShipFrameData> translucentShips = new ArrayList<>();
    private boolean hasPieces;
    private boolean hasMaterials;
    private int preparedFrameToken = -1;
    private ShipRenderView preparedView;
    private Frustum preparedFrustum;
    private final Matrix4f preparedCameraMatrix = new Matrix4f();
    private final PoseStack preparedPoseStack = new PoseStack();
    private int currentFrameToken = 0;
    private long lastLightPopulationGameTime = Long.MIN_VALUE;

    private final ShipBatchedShaderCache shaderCache = new ShipBatchedShaderCache();
    private final ShipTransformStorage fallbackTransformStorage = new ShipTransformStorage();
    private boolean fallbackTransformsUploaded = false;
    private final WeakHashMap<ShaderInstance, FallbackUniforms> fallbackUniforms = new WeakHashMap<>();
    private static final int SHIP_TRANSFORMS_TEXTURE_UNIT = 4;

    private AnimatedSpriteIndex animatedSpriteIndex;

    private final Matrix4d localToCameraRelScratch = new Matrix4d();
    private final Matrix4d modelViewScratch = new Matrix4d();
    private final Matrix4f clipMatrixScratch = new Matrix4f();
    private final Vector3d cameraInShip = new Vector3d();
    private final Matrix4d blockEntityCameraShip = new Matrix4d();
    private final Matrix4d blockEntityRenderMatrix = new Matrix4d();
    private final float[] shipFog = new float[2];
    private int shipFogFrameToken = -1;
    private float shipFogInputStart = Float.NaN;
    private float shipFogInputEnd = Float.NaN;
    private ClientLevel currentLevel;

    // Prepared frame state.
    private double preparedCamX = Double.NaN, preparedCamY = Double.NaN, preparedCamZ = Double.NaN;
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

    private final FloatBuffer matrixUploadBuf = MemoryUtil.memAllocFloat(16);
    private IntBuffer multiCounts = MemoryUtil.memAllocInt(128);
    private PointerBuffer multiOffsets = MemoryUtil.memAllocPointer(128);
    private IntBuffer multiBaseVertices = MemoryUtil.memAllocInt(128);
    private int multiCapacity = 128;

    private static final class ShipFrameData {
        final Matrix4f modelView = new Matrix4f();
        final Matrix4f localToCameraRel = new Matrix4f();
        final FrustumIntersection shipFrustum = new FrustumIntersection();
        double camShipX, camShipY, camShipZ;
        BatchedShipDrawable drawable;
        ShipMesh mesh;
        ShipPhysicalPiece piece;
        int clipStart, clipCount;
        ShipMaterialStack materials;
        boolean blended;
        int claimX, claimZ;
        double distanceSquared;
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

    public static boolean usesMesh(final ClientLevel level, final ClientShip ship) {
        return ShipRendererKt.getUsesBatchedRenderer(ship)
            || (!ShipRendererKt.getUsesTerrainChunkRenderer(ship) && SplitShipRenderer.split(level, ship.getId()));
    }

    /** Whether this renderer keeps a mesh of the ship, so its block and light changes must be forwarded here. */
    public static boolean meshesShip(final ClientLevel level, final ClientShip ship) {
        if (usesMesh(level, ship)) {
            return true;
        }
        synchronized (INSTANCE.inactiveLevels) {
            return INSTANCE.ships.containsKey(ship.getId());
        }
    }

    /** Whether this renderer draws the terrain-path ship this frame, so the Sodium terrain path must skip it. */
    public boolean drawsFarTerrainShip(final long shipId) {
        // Ships are only drawn here for the main view; the shader pack's shadow pass keeps them on the terrain path.
        return !ShipRenderViews.isNestedView() && farTerrainShips.contains(shipId)
            && !(frameShaderPack && IrisCompat.isRenderingShadowPass());
    }

    /** Call at the start of each frame, before any ship is drawn. */
    public void onFrameStart() {
        farTerrainShips.clear();
        farTerrainShips.addAll(nextFarTerrainShips);
    }

    private static float farTerrainDistanceBlocks(final boolean shaderPack) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() != VSRenderer.SODIUM) {
            return Float.POSITIVE_INFINITY;
        }
        if (shaderPack) {
            return LodCompat.renderDistanceBlocks() > 0
                ? Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0f * SHADER_PACK_FAR_TERRAIN_FRACTION
                : Float.POSITIVE_INFINITY;
        }
        float distance = LodCompat.overpaintDistanceBlocks();
        if (LodCompat.isDepthAvailableThisFrame()) {
            distance = Math.min(distance, Math.max(0.0f, LodCompat.nearClipDistanceBlocks() - 2.0f));
        }
        return distance;
    }

    public void setAnimatedSpriteIndex(final Object texturesKey, final List<TextureAtlasSprite> animatedSprites) {
        if (animatedSpriteIndex == null) {
            animatedSpriteIndex = new AnimatedSpriteIndex();
        }
        animatedSpriteIndex.rebuildIfNeeded(texturesKey, animatedSprites);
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
        synchronized (inactiveLevels) {
            final ShipRenderObject renderObject = ships.get(shipId);
            if (renderObject != null) renderObject.markSectionDirty(sx, sy, sz);
            for (final var meshes : inactiveLevels.values()) {
                final ShipRenderObject inactive = meshes.get(shipId);
                if (inactive != null) inactive.markSectionDirty(sx, sy, sz);
            }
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

    public boolean isSectionCompiled(final long shipId, final BlockPos pos) {
        final ShipRenderObject renderObject;
        synchronized (inactiveLevels) {
            renderObject = ships.get(shipId);
        }
        return renderObject != null && renderObject.isSectionCompiled(SectionPos.asLong(pos));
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

        drawOrder.clear();
        drawScratch.clear();
        // Under a shader pack, Sodium draws the loaded ships with the pack's terrain programs, except the far ones.
        frameShaderPack = ShipRenderConfig.shaderPackActive();
        final boolean nested = ShipRenderViews.isNestedView();
        final float farTerrain = nested ? Float.POSITIVE_INFINITY : farTerrainDistanceBlocks(frameShaderPack);
        final Vec3 camera = Float.isFinite(farTerrain) ? ShipRenderViews.getCameraPosition() : null;
        if (!nested) {
            nextFarTerrainShips.clear();
        }

        final String dimension = VSGameUtilsKt.getDimensionId(level);
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension())) {
                continue;
            }
            final long id = ship.getId();
            final boolean meshed = !frameShaderPack && usesMesh(level, ship);
            if (!frameShaderPack && !meshed && ShipRendererKt.getUsesFlywheelHull(ship)) {
                final ShipRenderObject renderer = FlywheelCompat.INSTANCE.blockEntityRenderer(ship);
                if (!renderer.getBlockEntities(level).isEmpty()) {
                    drawOrder.add(renderer);
                }
                continue;
            }
            final boolean drawnFar = !meshed && !nested && farTerrainShips.contains(id);
            // Under a shader pack, Sodium also draws the batched renderer's ships.
            final boolean terrainPath = ShipRendererKt.getUsesTerrainChunkRenderer(ship)
                || (frameShaderPack && ShipRendererKt.getUsesBatchedRenderer(ship));
            double farthestSq = -1.0;
            if (!meshed && camera != null && terrainPath && !SplitShipRenderer.split(level, id)) {
                farthestSq = VSClientGameUtils.farthestCornerDistanceSq(ship.getRenderAABB(), camera.x, camera.y,
                    camera.z);
            }
            final boolean prepareFar = farthestSq > Mth.square((double) Math.max(0.0f, farTerrain - FAR_TERRAIN_PREPARE_BLOCKS));
            // A nested view keeps the meshes of the outer view's far ships, without drawing them.
            final boolean keepFar = nested && ships.containsKey(id);
            if (!meshed && !drawnFar && !prepareFar && !keepFar) {
                continue;
            }
            presentScratch.add(id);
            ShipRenderObject renderObject;
            synchronized (inactiveLevels) {
                renderObject = ships.get(id);
                if (renderObject == null) {
                    renderObject = new ShipRenderObject(ship);
                    ships.put(id, renderObject);
                }
            }
            renderObject.ensureCompiled(level, dispatcher, compiler, animatedSpriteIndex);
            renderObject.drawnFar = drawnFar;
            if (meshed || drawnFar) {
                drawScratch.add(id);
            }
            if (renderObject.isBuilt()
                && farthestSq > Mth.square((double) Math.max(0.0f,
                    drawnFar ? farTerrain - FAR_TERRAIN_RETURN_BLOCKS : farTerrain))) {
                nextFarTerrainShips.add(id);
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
            for (final ShipRenderObject ship : ships.values()) {
                if (drawScratch.contains(ship.ship.getId())) {
                    drawOrder.add(ship);
                }
            }
        }
        DistantShips.collect(level, ships, drawOrder);
    }

    public boolean hasPendingDistantMeshes() {
        return currentLevel != null && DistantShips.hasPendingMeshes(currentLevel);
    }

    public void buildPendingDistantMeshes(final double camX, final double camY, final double camZ,
        final Frustum frustum) {
        if (currentLevel == null) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        final ShipRenderView view = ShipRenderViews.getCurrent();
        final Frustum viewFrustum = view == null ? frustum : view.getFrustum();
        DistantShips.buildPendingMeshes(currentLevel, Minecraft.getInstance().getBlockRenderer(),
            compiler, animatedSpriteIndex, viewFrustum, camX, camY, camZ, currentFrameToken);
    }

    public void drawLayer(final RenderType renderType, final PoseStack poseStack,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final Frustum frustum) {

        final int layerIndex = ShipSectionMesh.layerIndex(renderType);
        if (layerIndex < 0) {
            return;
        }
        final ShipRenderView view = ShipRenderViews.getCurrent();
        if (view != null && view.getLevel() != currentLevel) beginFrame(view.getLevel());
        if (drawOrder.isEmpty()) {
            if (renderType == RenderType.solid()) {
                buildPendingDistantMeshes(camX, camY, camZ, frustum);
            }
            return;
        }
        RenderSystem.assertOnRenderThread();

        prepareFrameData(poseStack, camX, camY, camZ, projectionMatrix, frustum);
        drawPreparedLayer(renderType, layerIndex, camX, camY, camZ, projectionMatrix, false);
    }

    public boolean hasDeferredShips() {
        return hasDeferredShips && preparedFrameToken == currentFrameToken
            && deferredDrawnFrameToken != currentFrameToken && !drawOrder.isEmpty();
    }

    public void drawDeferredShips(final Matrix4f projectionMatrix) {
        if (!hasDeferredShips || preparedFrameToken != currentFrameToken
            || deferredDrawnFrameToken == currentFrameToken || drawOrder.isEmpty()) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        for (final RenderType layer : ShipSectionMesh.CHUNK_LAYERS) {
            drawDeferredLayer(layer, projectionMatrix);
        }
        finishDeferredShips();
    }

    public void drawDeferredLayer(final RenderType layer, final Matrix4f projectionMatrix) {
        if (!hasDeferredShips || preparedFrameToken != currentFrameToken
            || deferredDrawnFrameToken == currentFrameToken || drawOrder.isEmpty()) {
            return;
        }
        final int layerIndex = ShipSectionMesh.layerIndex(layer);
        if (layerIndex < 0) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        drawPreparedLayer(layer, layerIndex, preparedCamX, preparedCamY, preparedCamZ,
            projectionMatrix, true);
    }

    public void finishDeferredShips() {
        if (preparedFrameToken == currentFrameToken) {
            deferredDrawnFrameToken = currentFrameToken;
        }
    }

    private void drawPreparedLayer(final RenderType renderType, final int layerIndex,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final boolean deferredPass) {

        final int layerBit = 1 << layerIndex;
        final int activeMask = deferredPass ? deferredActiveLayerMask : activeLayerMask;
        if ((activeMask & layerBit) == 0) {
            if (!deferredPass && renderType == RenderType.solid() && ShipRenderViews.hasOverlayListeners()) {
                renderType.setupRenderState();
                try {
                    ShipRenderViews.recordTerrain(preparedPoseStack, projectionMatrix, camX, camY, camZ);
                } finally {
                    renderType.clearRenderState();
                }
            }
            return;
        }

        if (frameShaderPack) {
            if (!deferredPass) {
                drawPreparedLayerShaderPack(renderType, layerIndex, projectionMatrix);
            }
            return;
        }

        // Split pieces, ship materials, tripwire (index 4), and failed shader compiles use Mojang's ShaderInstance.
        if (hasPieces || hasMaterials || ShipBatchedShaderCache.shaderNamesForLayer(layerIndex) == null) {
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
        try {
            if (!deferredPass && renderType == RenderType.solid()) {
                ShipRenderViews.recordTerrain(preparedPoseStack, projectionMatrix, camX, camY, camZ);
            }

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

            updateShipFog();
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
                final ShipMesh mesh = data.mesh;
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
        } finally {
            GlStateManager._glUseProgram(0);
            LodCompat.unbindShipShader();
            VertexBuffer.unbind();
            renderType.clearRenderState();
        }
    }

    private void drawPreparedLayerShaderPack(final RenderType renderType, final int layerIndex,
        final Matrix4f projectionMatrix) {
        final int layerBit = 1 << layerIndex;
        final boolean sorted = ShipSectionMesh.isSorted(layerIndex);
        final Runnable endBlockProgram = IrisCompat.beginBlockProgram();
        renderType.setupRenderState();
        final ShaderInstance shader = RenderSystem.getShader();
        boolean applied = false;
        try {
            if (shader == null) {
                return;
            }
            for (int k = 0; k < 12; ++k) {
                shader.setSampler("Sampler" + k, RenderSystem.getShaderTexture(k));
            }
            if (shader.PROJECTION_MATRIX != null) shader.PROJECTION_MATRIX.set(projectionMatrix);
            if (shader.INVERSE_VIEW_ROTATION_MATRIX != null) {
                shader.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
            }
            if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
            updateShipFog();
            if (shader.FOG_START != null) shader.FOG_START.set(shipFog[0]);
            if (shader.FOG_END != null) shader.FOG_END.set(shipFog[1]);
            if (shader.FOG_COLOR != null) shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            if (shader.FOG_SHAPE != null) shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
            if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
            RenderSystem.setupShaderLights(shader);

            for (int shipIdx = 0; shipIdx < frameData.size(); shipIdx++) {
                final ShipFrameData data = frameData.get(shipIdx);
                if (!data.visible || data.mesh == null || (data.visibleLayerMask & layerBit) == 0) {
                    continue;
                }
                if (sorted) {
                    final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
                    final int[] order = data.sortedOrderIndices;
                    for (int i = visible.size() - 1; i >= 0; i--) {
                        final ShipMesh.SectionRecord sec = visible.get(order[i]);
                        if (sec.sortedMesh == null) continue;
                        final VertexBuffer buffer = sec.sortedMesh.getBuffer(layerIndex);
                        if (buffer == null) continue;
                        applyShaderPackDraw(shader, data, (float) (sec.originX - data.camShipX),
                            (float) (sec.originY - data.camShipY), (float) (sec.originZ - data.camShipZ));
                        applied = true;
                        buffer.bind();
                        buffer.draw();
                    }
                } else {
                    final ShipLayerArena arena = data.mesh.arenas[layerIndex];
                    if (arena == null || arena.isEmpty()) continue;
                    final int drawCount = buildVisibleArenaDraws(data, layerIndex);
                    if (drawCount <= 0) continue;
                    applyShaderPackDraw(shader, data, data.mergedOffsetX, data.mergedOffsetY, data.mergedOffsetZ);
                    applied = true;
                    arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, drawCount);
                }
            }
        } finally {
            if (applied) {
                shaderPackFade.restore();
                if (shader.CHUNK_OFFSET != null) shader.CHUNK_OFFSET.set(0.0f, 0.0f, 0.0f);
                shader.clear();
            }
            VertexBuffer.unbind();
            renderType.clearRenderState();
            endBlockProgram.run();
        }
    }

    private void applyShaderPackDraw(final ShaderInstance shader, final ShipFrameData data, final float offsetX,
        final float offsetY, final float offsetZ) {
        if (shader.CHUNK_OFFSET != null) {
            shader.CHUNK_OFFSET.set(offsetX, offsetY, offsetZ);
            if (shader.MODEL_VIEW_MATRIX != null) shader.MODEL_VIEW_MATRIX.set(data.modelView);
        } else if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(shaderPackModelView.set(data.modelView).translate(offsetX, offsetY, offsetZ));
        }
        shader.apply();
        shaderPackFade.apply(shader.getId(), shaderPackDistance);
    }

    private void updateShipFog() {
        final float start = RenderSystem.getShaderFogStart();
        final float end = RenderSystem.getShaderFogEnd();
        if (shipFogFrameToken == currentFrameToken && start == shipFogInputStart && end == shipFogInputEnd) {
            return;
        }
        shipFogFrameToken = currentFrameToken;
        shipFogInputStart = start;
        shipFogInputEnd = end;
        shipFog[0] = start;
        shipFog[1] = end;
        LodCompat.adjustShipFog(shipFog);
    }

    void drawMaskLayer(final ShipMesh mesh, final int layerIndex) {
        final ShipLayerArena arena = mesh.arenas[layerIndex];
        if (arena == null || arena.isEmpty()) {
            return;
        }
        int draws = 0;
        for (int i = 0; i < mesh.sections.size(); i++) {
            final ShipLayerArena.Slice slice = mesh.sections.get(i).slices[layerIndex];
            if (slice != null) {
                draws = appendMultiRun(slice.firstQuad, slice.quadCount, draws);
            }
        }
        if (draws > 0) {
            arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, draws);
        }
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

    private static void uploadMatrix4f(final int location, final FloatBuffer buf, final Matrix4f matrix) {
        buf.clear();
        matrix.get(buf);
        GL20.glUniformMatrix4fv(location, false, buf);
    }

    private void uploadMatrix4f(final int location, final Matrix4f matrix) {
        uploadMatrix4f(location, matrixUploadBuf, matrix);
    }

    private void drawPreparedLayerFallback(final RenderType renderType, final int layerIndex,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final boolean deferredPass) {

        final boolean splitTripwire = hasPieces && renderType == RenderType.tripwire();
        drawPreparedLayerFallbackPass(renderType, layerIndex, camX, camY, camZ, projectionMatrix, deferredPass,
            splitTripwire, false);
        if (splitTripwire) {
            drawPreparedLayerFallbackPass(renderType, layerIndex, camX, camY, camZ, projectionMatrix, deferredPass,
                true, true);
        }
    }

    private void drawPreparedLayerFallbackPass(final RenderType renderType, final int layerIndex,
        final double camX, final double camY, final double camZ, final Matrix4f projectionMatrix,
        final boolean deferredPass, final boolean separatePieces, final boolean piecesOnly) {

        renderType.setupRenderState();
        ShaderInstance shader = null;
        boolean shaderApplied = false;
        int shipIndexLoc = -1;
        int clipRangeLoc = -1;
        Uniform chunkOffsetUniform = null;
        ShipMaterialUniforms materialUniforms = null;
        int previousTable = -1;

        try {
            if (!deferredPass && !piecesOnly && renderType == RenderType.solid()) {
                ShipRenderViews.recordTerrain(preparedPoseStack, projectionMatrix, camX, camY, camZ);
            }

            shader = VSRenderTypes.Companion.shipBatchedShaderFor(
                piecesOnly ? RenderType.translucent() : renderType);
            final boolean usingBatchedShader = shader != null;
            if (shader == null) {
                shader = VSRenderTypes.Companion.shipShaderFor(renderType);
            }
            if (shader == null) {
                shader = RenderSystem.getShader();
            }
            if (shader == null) {
                return;
            }

            if (usingBatchedShader && !fallbackTransformsUploaded) {
                fallbackTransformStorage.beginFrame();
                for (int i = 0; i < frameData.size(); i++) {
                    final ShipFrameData data = frameData.get(i);
                    if (data.visible) {
                        data.fallbackTransformIndex =
                            fallbackTransformStorage.append(data.modelView, data.localToCameraRel);
                        data.clipStart = data.clipCount != 0 && data.piece != null
                            ? fallbackTransformStorage.appendPlanes(
                                data.piece.getClippingPlanes(), preparedCamX, preparedCamY, preparedCamZ)
                            : 0;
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
            updateShipFog();
            if (shader.FOG_START != null) shader.FOG_START.set(shipFog[0]);
            if (shader.FOG_END != null) shader.FOG_END.set(shipFog[1]);
            if (shader.FOG_COLOR != null) shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            if (shader.FOG_SHAPE != null) shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
            if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
            RenderSystem.setupShaderLights(shader);
            shader.apply();
            shaderApplied = true;

            final Uniform modelViewUniform = shader.MODEL_VIEW_MATRIX;
            chunkOffsetUniform = shader.CHUNK_OFFSET;
            final boolean sorted = ShipSectionMesh.isSorted(layerIndex);
            final int layerBit = 1 << layerIndex;
            final boolean translucent = renderType == RenderType.translucent();
            materialUniforms = usingBatchedShader ? ShipMaterialUniforms.forShader(shader) : null;
            final boolean useBlendedOrder = translucent && !translucentShips.isEmpty();
            final boolean depthWrite = useBlendedOrder && GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            final ArrayList<ShipFrameData> passList = useBlendedOrder ? translucentShips : frameData;
            if (usingBatchedShader) {
                final FallbackUniforms uniforms = fallbackUniforms.computeIfAbsent(shader,
                    s -> new FallbackUniforms(s.getId()));
                ShipShadowRenderer.bind(uniforms.shadow);
                fallbackTransformStorage.bind(SHIP_TRANSFORMS_TEXTURE_UNIT);
                setInt(uniforms.shipTransforms, SHIP_TRANSFORMS_TEXTURE_UNIT);
                shipIndexLoc = uniforms.shipIndex;
                clipRangeLoc = uniforms.clipRange;

                setInt(uniforms.dynamicShipLighting, frameDynamicLight ? 1 : 0);
                setInt(uniforms.shipToWorldLighting, frameShipLight ? 1 : 0);
                setInt(uniforms.betterShipShading, VSGameConfig.CLIENT.getBetterVanillaShipShading() ? 1 : 0);
                if (frameAnyLod) {
                    LodCompat.bindShipShader(uniforms.lod);
                } else {
                    LodCompat.disableShipShader(uniforms.lod);
                }
                if (frameDynamicLight) {
                    VsDynamicLight.getLightStorage().bind(
                        VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
                }
                setInt(uniforms.lightSections, VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT);
                setInt(uniforms.lightLut, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
                if (frameShipLight) VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                setInt(uniforms.shipEmitters, VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                setInt(uniforms.shipEmitterCount, frameShipLight ? frameEmitterCount : 0);

                final int originX = (int) Math.floor(camX);
                final int originY = (int) Math.floor(camY);
                final int originZ = (int) Math.floor(camZ);
                if (uniforms.renderOrigin >= 0) GL20.glUniform3i(uniforms.renderOrigin, originX, originY, originZ);
                if (uniforms.cameraFrac >= 0) {
                    GL20.glUniform3f(uniforms.cameraFrac, (float) (camX - originX), (float) (camY - originY),
                        (float) (camZ - originZ));
                }
            }
            if (materialUniforms != null) {
                previousTable = materialUniforms.bindTable(ShipRenderViews.getMaterialTable());
            }
            for (int shipIdx = 0; shipIdx < passList.size(); shipIdx++) {
                final ShipFrameData data = passList.get(shipIdx);
                if (!data.visible || data.deferred != deferredPass || data.mesh == null) {
                    continue;
                }
                if (data.blended && !translucent && renderType != RenderType.tripwire()) {
                    continue;
                }
                if (!data.blended && (data.visibleLayerMask & layerBit) == 0) {
                    continue;
                }
                if (separatePieces && (data.piece != null) != piecesOnly) {
                    continue;
                }
                if (data.clipCount != 0 && clipRangeLoc < 0) {
                    continue;
                }

                if (data.blended) {
                    if (clipRangeLoc >= 0) GL20.glUniform2i(clipRangeLoc, data.clipStart, data.clipCount);
                    if (materialUniforms != null) materialUniforms.select(data.materials);
                    setFallbackShipTransform(data, usingBatchedShader, shipIndexLoc, modelViewUniform);
                    RenderSystem.depthMask(false);
                    try {
                        drawBlendedHull(data, chunkOffsetUniform, materialUniforms);
                        if ((data.visibleLayerMask & layerBit) != 0) {
                            drawFallbackSections(data, layerIndex, chunkOffsetUniform, materialUniforms);
                        }
                    } finally {
                        RenderSystem.depthMask(depthWrite);
                    }
                    continue;
                }

                if (sorted) {
                    final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
                    final int[] order = data.sortedOrderIndices;
                    boolean preparedShip = false;
                    for (int i = visible.size() - 1; i >= 0; i--) {
                        final ShipMesh.SectionRecord sec = visible.get(order[i]);
                        if (sec.sortedMesh == null) continue;
                        final VertexBuffer buffer = sec.sortedMesh.getBuffer(layerIndex);
                        if (buffer == null) continue;
                        if (!preparedShip) {
                            if (clipRangeLoc >= 0) GL20.glUniform2i(clipRangeLoc, data.clipStart, data.clipCount);
                            if (materialUniforms != null) materialUniforms.select(data.materials);
                            setFallbackShipTransform(data, usingBatchedShader, shipIndexLoc, modelViewUniform);
                            preparedShip = true;
                        }
                        if (materialUniforms != null && data.materials != null) {
                            materialUniforms.origin(sec.originX - data.claimX, sec.originY, sec.originZ - data.claimZ);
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
                    final ShipMesh mesh = data.mesh;
                    final ShipLayerArena arena = mesh.arenas[layerIndex];
                    if (arena == null || arena.isEmpty()) continue;
                    final int drawCount = buildVisibleArenaDraws(data, layerIndex);
                    if (drawCount <= 0) continue;
                    if (clipRangeLoc >= 0) GL20.glUniform2i(clipRangeLoc, data.clipStart, data.clipCount);
                    if (materialUniforms != null) materialUniforms.select(data.materials);
                    if (materialUniforms != null && data.materials != null) {
                        materialUniforms.origin(mesh.refX - data.claimX, mesh.refY, mesh.refZ - data.claimZ);
                    }
                    setFallbackShipTransform(data, usingBatchedShader, shipIndexLoc, modelViewUniform);
                    if (chunkOffsetUniform != null) {
                        chunkOffsetUniform.set(data.mergedOffsetX, data.mergedOffsetY, data.mergedOffsetZ);
                        chunkOffsetUniform.upload();
                    }
                    arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, drawCount);
                }
            }
        } finally {
            if (clipRangeLoc >= 0) GL20.glUniform2i(clipRangeLoc, 0, 0);
            if (materialUniforms != null) materialUniforms.select(null);
            ShipMaterialUniforms.restoreTable(previousTable);
            if (chunkOffsetUniform != null) {
                chunkOffsetUniform.set(0.0f, 0.0f, 0.0f);
            }
            if (shaderApplied) {
                shader.clear();
            }
            LodCompat.unbindShipShader();
            VertexBuffer.unbind();
            renderType.clearRenderState();
        }
    }

    private void drawFallbackSections(final ShipFrameData data, final int layerIndex,
        final Uniform chunkOffsetUniform, final ShipMaterialUniforms materialUniforms) {
        final ArrayList<ShipMesh.SectionRecord> visible = data.visibleSections;
        final int[] order = data.sortedOrderIndices;
        for (int i = visible.size() - 1; i >= 0; i--) {
            final ShipMesh.SectionRecord sec = visible.get(order[i]);
            if (sec.sortedMesh == null) continue;
            final VertexBuffer buffer = sec.sortedMesh.getBuffer(layerIndex);
            if (buffer == null) continue;
            if (materialUniforms != null && data.materials != null) {
                materialUniforms.origin(sec.originX - data.claimX, sec.originY, sec.originZ - data.claimZ);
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
    }

    private void drawBlendedHull(final ShipFrameData data, final Uniform chunkOffset,
        final ShipMaterialUniforms uniforms) {
        if (chunkOffset != null) {
            chunkOffset.set(data.mergedOffsetX, data.mergedOffsetY, data.mergedOffsetZ);
            chunkOffset.upload();
        }
        if (uniforms != null && data.materials != null) {
            uniforms.origin(data.mesh.refX - data.claimX, data.mesh.refY, data.mesh.refZ - data.claimZ);
        }
        for (int layer = 0; layer < ShipSectionMesh.CHUNK_LAYERS.length; layer++) {
            final RenderType type = ShipSectionMesh.CHUNK_LAYERS[layer];
            if (type == RenderType.translucent() || type == RenderType.tripwire()) continue;
            final ShipLayerArena arena = data.mesh.arenas[layer];
            if (arena == null || arena.isEmpty()) continue;
            final int drawCount = buildVisibleArenaDraws(data, layer);
            if (drawCount <= 0) continue;
            if (uniforms != null) uniforms.setDeferredLayer(type);
            arena.drawMulti(multiCounts, multiOffsets, multiBaseVertices, drawCount);
        }
        if (uniforms != null) uniforms.setDeferredLayer(RenderType.translucent());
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
        final FallbackUniforms uniforms = new FallbackUniforms(programId);
        ShipShadowRenderer.bind(uniforms.shadow);
        final boolean dynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        final boolean shipLight = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        setInt(uniforms.dynamicShipLighting, dynamicLight ? 1 : 0);
        setInt(uniforms.shipToWorldLighting, shipLight ? 1 : 0);
        setInt(uniforms.betterShipShading, VSGameConfig.CLIENT.getBetterVanillaShipShading() ? 1 : 0);
        if (dynamicLight) {
            VsDynamicLight.getLightStorage().bind(
                VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        }

        setInt(uniforms.lightSections, VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT);
        setInt(uniforms.lightLut, VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT);
        if (shipLight) VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(uniforms.shipEmitters, VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(uniforms.shipEmitterCount, shipLight ? VsDynamicLight.getShipEmitterList().size() : 0);

        final int originX = (int) Math.floor(camX);
        final int originY = (int) Math.floor(camY);
        final int originZ = (int) Math.floor(camZ);
        if (uniforms.renderOrigin >= 0) {
            GL20.glUniform3i(uniforms.renderOrigin, originX, originY, originZ);
        }
        if (uniforms.cameraFrac >= 0) {
            GL20.glUniform3f(uniforms.cameraFrac,
                (float) (camX - originX), (float) (camY - originY), (float) (camZ - originZ));
        }
    }

    public ShipGeometryMask geometryMask(final ShipMaskTarget target, final ClientShip ship, final ShipRenderView view,
        final ShipMaskTerrain terrain) {
        final ShaderInstance shader = VSRenderTypes.Companion.getShipMaskShader();
        if (shader == null || !usesMesh(view.getLevel(), ship)) return null;
        final ShipRenderObject object;
        synchronized (inactiveLevels) {
            final var meshes = currentLevel == view.getLevel() ? ships : inactiveLevels.get(view.getLevel());
            object = meshes == null ? null : meshes.get(ship.getId());
        }
        if (object == null || object.ship != ship || object.isEmpty()) return null;
        return target.render(terrain, ship.getRenderAABB(), () ->
            ShipMaskDraw.draw(shader, terrain, ship, object.getMesh(), ShipRenderViews.materialsFor(ship)));
    }

    private static void setInt(final int location, final int value) {
        if (location >= 0) {
            GL20.glUniform1i(location, value);
        }
    }

    private static final class FallbackUniforms {
        final ShipShadowUniforms shadow;
        final LodCompat.ShipShaderUniforms lod;
        final int shipTransforms;
        final int shipIndex;
        final int clipRange;
        final int dynamicShipLighting;
        final int shipToWorldLighting;
        final int betterShipShading;
        final int lightSections;
        final int lightLut;
        final int shipEmitters;
        final int shipEmitterCount;
        final int renderOrigin;
        final int cameraFrac;

        FallbackUniforms(final int programId) {
            shadow = ShipShadowUniforms.lookup(programId);
            lod = LodCompat.ShipShaderUniforms.lookup(programId);
            shipTransforms = GL20.glGetUniformLocation(programId, "ShipTransforms");
            shipIndex = GL20.glGetUniformLocation(programId, "ShipIndex");
            clipRange = GL20.glGetUniformLocation(programId, "vs_ClipRange");
            dynamicShipLighting = GL20.glGetUniformLocation(programId, "u_VsDynamicShipLighting");
            shipToWorldLighting = GL20.glGetUniformLocation(programId, "u_VsShipToWorldLighting");
            betterShipShading = GL20.glGetUniformLocation(programId, "u_VsBetterShipShading");
            lightSections = GL20.glGetUniformLocation(programId, "u_VsLightSections");
            lightLut = GL20.glGetUniformLocation(programId, "u_VsLightLut");
            shipEmitters = GL20.glGetUniformLocation(programId, "u_VsShipEmitters");
            shipEmitterCount = GL20.glGetUniformLocation(programId, "u_VsShipEmitterCount");
            renderOrigin = GL20.glGetUniformLocation(programId, "u_VsRenderOrigin");
            cameraFrac = GL20.glGetUniformLocation(programId, "u_VsCameraFrac");
        }
    }

    private void prepareFrameData(final PoseStack levelPoseStack, final double camX, final double camY,
        final double camZ, final Matrix4f projectionMatrix, final Frustum frustum) {
        final ShipRenderView view = ShipRenderViews.getCurrent();
        final Frustum viewFrustum = view == null ? frustum : view.getFrustum();
        final Matrix4f cameraMatrix = levelPoseStack.last().pose();
        if (preparedFrameToken == currentFrameToken && preparedView == view && preparedFrustum == viewFrustum
            && camX == preparedCamX && camY == preparedCamY && camZ == preparedCamZ
            && preparedCameraMatrix.equals(cameraMatrix)) {
            return;
        }
        preparedFrameToken = currentFrameToken;
        preparedView = view;
        preparedFrustum = viewFrustum;
        preparedCameraMatrix.set(cameraMatrix);
        preparedPoseStack.last().pose().set(cameraMatrix);
        preparedPoseStack.last().normal().set(levelPoseStack.last().normal());
        fallbackTransformsUploaded = false;
        shipFogFrameToken = -1;

        translucentShips.clear();
        hasPieces = false;
        hasMaterials = false;
        boolean hasBlended = false;
        int count = 0;

        preparedCamX = camX;
        preparedCamY = camY;
        preparedCamZ = camZ;
        hasDeferredShips = false;
        deferredDrawnFrameToken = -1;
        activeLayerMask = 0;
        deferredActiveLayerMask = 0;
        frameAnyGlow = false;
        frameAnyLod = false;

        frameDynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        frameShipLight = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        final boolean shipShadows = ShipShadowRenderer.isActive();
        final boolean betterShading = VSGameConfig.CLIENT.getBetterVanillaShipShading();
        frameShadeStrength = (float) VSGameConfig.CLIENT.getShipShadeStrength();

        int baseFeatures = 0;
        if (frameDynamicLight) baseFeatures |= ShipBatchedShaderCache.FEAT_DYNAMIC_LIGHT;
        if (shipShadows) baseFeatures |= ShipBatchedShaderCache.FEAT_SHIP_SHADOWS;
        if (betterShading) baseFeatures |= ShipBatchedShaderCache.FEAT_BETTER_SHADING;

        final boolean lodDepthAvailable = LodCompat.isDepthAvailableThisFrame();
        final float lodNearClip = lodDepthAvailable ? Math.max(0.0f, LodCompat.nearClipDistanceBlocks() - 2.0f) : Float.POSITIVE_INFINITY;
        final double lodNearClipSq = Float.isFinite(lodNearClip) ? (double) lodNearClip * lodNearClip : Double.POSITIVE_INFINITY;

        final VsShipEmitterList emitterList = frameShipLight ? VsDynamicLight.getShipEmitterList() : null;
        frameEmitterCount = emitterList != null ? emitterList.size() : 0;

        final float overpaint = LodCompat.overpaintDistanceBlocks();
        final double overpaintSq = Float.isFinite(overpaint) ? (double) overpaint * overpaint : Double.POSITIVE_INFINITY;
        final boolean shaderPackLod = frameShaderPack && LodCompat.renderDistanceBlocks() > 0;
        double farthestShipSq = 0.0;
        DistantShips.buildPendingMeshes(currentLevel, Minecraft.getInstance().getBlockRenderer(),
            compiler, animatedSpriteIndex, viewFrustum, camX, camY, camZ, currentFrameToken);
        final Vector3d camScratch = cameraInShip;

        final var allShips = currentLevel != null ? VSGameUtilsKt.getAllShips(currentLevel) : null;
        final boolean worldHasPieces = allShips != null && !allShips.getSplitShipIds().isEmpty();
        final boolean hasHidden = ShipRenderViews.hasHiddenShips();
        final boolean hasFrameMaterials = ShipRenderViews.hasActiveMaterials();
        final Integer distLimit = ShipRenderViews.shipRenderDistanceLimitBlocks();
        final double maxShipDistSq = distLimit != null ? (double) distLimit * distLimit : -1.0;
        final int translucentLayerBit = 1 << ShipSectionMesh.layerIndex(RenderType.translucent());

        for (int i = 0; i < drawOrder.size(); i++) {
            final BatchedShipDrawable renderObject = drawOrder.get(i);
            final ShipRenderObject loaded = renderObject instanceof ShipRenderObject sro ? sro : null;
            final List<ShipPhysicalPiece> pieces = loaded != null && worldHasPieces
                ? allShips.getSplitPieces(loaded.ship.getId()) : List.of();
            final int instanceCount = Math.max(1, pieces.size());

            for (int p = 0; p < instanceCount; p++) {
                final ShipPhysicalPiece piece = pieces.isEmpty() ? null : ShipPieceRenderFrames.rendered(pieces.get(p));
                if (count == frameData.size()) {
                    frameData.add(new ShipFrameData());
                }
                final ShipFrameData data = frameData.get(count++);
                data.drawable = renderObject;
                data.piece = piece;
                data.clipStart = 0;
                data.clipCount = piece == null ? 0 : piece.getClippingPlanes().size();
                data.mesh = renderObject.getMesh();
                data.materials = null;
                data.blended = false;
                data.deferred = false;
                data.clearVisibleSections();

                if (loaded == null && (renderObject.isEmpty() || data.mesh == null)) {
                    data.visible = false;
                    continue;
                }

                if (loaded != null && hasHidden && !ShipRenderViews.shouldRenderShip(loaded.ship)) {
                    data.visible = false;
                    continue;
                }

                final AABBdc worldAABB = piece == null ? renderObject.renderWorldAABB() : piece.getWorldBounds();
                if ((maxShipDistSq >= 0.0 && VSClientGameUtils.distanceToAabbSq(worldAABB, camX, camY, camZ) > maxShipDistSq)
                    || (viewFrustum != null && !viewFrustum.isVisible(VectorConversionsMCKt.toMinecraft(worldAABB)))) {
                    data.visible = false;
                    continue;
                }

                if (piece == null) {
                    camScratch.set(camX, camY, camZ).sub(renderObject.renderPosition());
                    renderObject.renderRotation().transformInverse(camScratch);
                    final Vector3dc scaling = renderObject.renderScaling();
                    camScratch.x /= scaling.x();
                    camScratch.y /= scaling.y();
                    camScratch.z /= scaling.z();
                    camScratch.add(renderObject.renderPositionInModel());
                    data.positiveScale = scaling.x() > 0.0 && scaling.y() > 0.0 && scaling.z() > 0.0;
                } else {
                    piece.getWorldToShip().transformPosition(camScratch.set(camX, camY, camZ));
                    final Vector3dc scaling = renderObject.renderScaling();
                    data.positiveScale = scaling.x() > 0.0 && scaling.y() > 0.0 && scaling.z() > 0.0;
                }
                data.camShipX = camScratch.x;
                data.camShipY = camScratch.y;
                data.camShipZ = camScratch.z;

                ShipRenderMatrices.prepare(
                    piece == null ? renderObject.renderShipToWorld() : piece.getShipToWorld(),
                    levelPoseStack.last().pose(),
                    camX, camY, camZ, data.camShipX, data.camShipY, data.camShipZ,
                    localToCameraRelScratch, modelViewScratch, data.modelView, data.localToCameraRel);

                clipMatrixScratch.set(projectionMatrix).mul(data.modelView);
                data.shipFrustum.set(clipMatrixScratch);

                final ShipMesh mesh = data.mesh;
                if (renderObject.isEmpty() || mesh == null) {
                    // Keep empty-mesh loaded ships visible so block-entity-only ships still render their block entities.
                    data.visible = loaded != null;
                    continue;
                }

                if (loaded != null && hasFrameMaterials) {
                    data.materials = ShipRenderViews.materialsFor(loaded.ship);
                    if (data.materials != null) {
                        hasMaterials = true;
                        data.claimX = loaded.ship.getChunkClaim().getXStart() << 4;
                        data.claimZ = loaded.ship.getChunkClaim().getZStart() << 4;
                        data.blended = data.materials.getBlended() &&
                            ShipMaterialUniforms.forShader(VSRenderTypes.Companion.getShipBatchedTranslucentShader()) != null;
                    }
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
                hasPieces |= piece != null;
                hasBlended |= data.blended;

                final double farthestSq = shaderPackLod || overpaintSq != Double.POSITIVE_INFINITY
                    || lodNearClipSq != Double.POSITIVE_INFINITY
                    ? VSClientGameUtils.farthestCornerDistanceSq(worldAABB, camX, camY, camZ)
                    : 0.0;
                if (shaderPackLod) farthestShipSq = Math.max(farthestShipSq, farthestSq);
                if (overpaintSq != Double.POSITIVE_INFINITY && farthestSq > overpaintSq) {
                    data.deferred = true;
                    hasDeferredShips = true;
                    deferredActiveLayerMask |= data.visibleLayerMask;
                    if (data.blended) deferredActiveLayerMask |= translucentLayerBit;
                } else {
                    activeLayerMask |= data.visibleLayerMask;
                    if (data.blended) activeLayerMask |= translucentLayerBit;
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
        shaderPackDistance = (float) Math.sqrt(farthestShipSq);
        while (frameData.size() > count) {
            frameData.remove(frameData.size() - 1);
        }
        if (hasBlended) {
            for (int i = 0; i < frameData.size(); i++) {
                final ShipFrameData data = frameData.get(i);
                if (!data.visible || data.mesh == null) continue;
                data.distanceSquared = data.piece == null
                    ? data.drawable.renderPosition().distanceSquared(camX, camY, camZ)
                    : data.piece.getWorldBounds().center(camScratch).distanceSquared(camX, camY, camZ);
                translucentShips.add(data);
            }
            translucentShips.sort((a, b) -> Double.compare(b.distanceSquared, a.distanceSquared));
        }
    }

    private ShipFrameData findFrameData(final ShipRenderObject renderObject, final int shipIdx) {
        if (!hasPieces && shipIdx < frameData.size()) {
            final ShipFrameData direct = frameData.get(shipIdx);
            if (direct.drawable == renderObject) {
                return direct;
            }
        }
        for (int i = 0; i < frameData.size(); i++) {
            final ShipFrameData data = frameData.get(i);
            if (data.drawable == renderObject) {
                return data;
            }
        }
        return null;
    }

    public void renderBlockEntities(final ClientLevel level, final PoseStack poseStack,
        final MultiBufferSource bufferSource, final Camera camera, final float partialTick) {
        if (currentLevel != null && currentLevel != level && ShipRenderViews.getCurrent() != null) {
            beginFrame(level);
        }
        if (drawOrder.isEmpty()) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        final BlockEntityRenderDispatcher dispatcher =
            Minecraft.getInstance().getBlockEntityRenderDispatcher();
        final Vec3 cam = camera.getPosition();
        final boolean hasFrame = preparedFrameToken == currentFrameToken;
        final var allShips = VSGameUtilsKt.getAllShips(level);
        final boolean worldHasPieces = !allShips.getSplitShipIds().isEmpty();
        final boolean hasHidden = ShipRenderViews.hasHiddenShips();

        for (int shipIdx = 0; shipIdx < drawOrder.size(); shipIdx++) {
            if (!(drawOrder.get(shipIdx) instanceof final ShipRenderObject renderObject)) {
                continue;
            }
            // Ships of the terrain path drawn here for their LOD handling keep their block entities on that path.
            if (frameShaderPack || renderObject.drawnFar) {
                continue;
            }
            if (hasHidden && !ShipRenderViews.shouldRenderShip(renderObject.ship)) {
                continue;
            }
            final List<ShipPhysicalPiece> pieces = worldHasPieces
                ? allShips.getSplitPieces(renderObject.ship.getId()) : List.of();
            final ShipFrameData data = pieces.isEmpty() && hasFrame ? findFrameData(renderObject, shipIdx) : null;
            if (data != null && !data.visible) {
                continue;
            }
            final List<BlockEntity> shipBlockEntities = renderObject.getBlockEntities(level);
            if (shipBlockEntities.isEmpty()) {
                continue;
            }
            final BlockEntityRenderer<BlockEntity>[] renderers = renderObject.blockEntityRenderers(dispatcher);
            final ShipTransform transform = renderObject.ship.getRenderTransform();
            final Matrix4dc shipToWorld = transform.getShipToWorld();
            final Vec3 localCamera = data == null
                ? blockEntityCamera(transform, cam)
                : new Vec3(data.camShipX, data.camShipY, data.camShipZ);
            blockEntityCameraShip.translation(-cam.x, -cam.y, -cam.z).mul(shipToWorld);
            for (int i = 0; i < shipBlockEntities.size(); i++) {
                final BlockEntity blockEntity = shipBlockEntities.get(i);
                final BlockEntityRenderer<BlockEntity> renderer = renderers[i];
                if (renderer == null) {
                    continue;
                }
                final BlockPos pos = blockEntity.getBlockPos();
                if (!pieces.isEmpty()) {
                    ShipPieceBuffers.draw(pieces, pos, poseStack, cam, bufferSource,
                        (pose, buffers) -> dispatcher.render(blockEntity, partialTick, pose, buffers));
                    continue;
                }
                // Skip what the dispatcher would not draw anyway, before the pose work and the dispatcher call.
                if (!renderer.shouldRender(blockEntity, blockEntityView(localCamera, pos, transform.getScaling()))) {
                    continue;
                }
                if (data != null && !renderer.shouldRenderOffScreen(blockEntity)) {
                    final float rx = (float) (pos.getX() - data.camShipX);
                    final float ry = (float) (pos.getY() - data.camShipY);
                    final float rz = (float) (pos.getZ() - data.camShipZ);
                    if (!data.shipFrustum.testAab(
                        rx - 2.0f, ry - 2.0f, rz - 2.0f,
                        rx + 3.0f, ry + 3.0f, rz + 3.0f)) {
                        continue;
                    }
                }
                poseStack.pushPose();
                blockEntityRenderMatrix.set(blockEntityCameraShip).translate(pos.getX(), pos.getY(), pos.getZ());
                VectorConversionsMCKt.multiply(poseStack, blockEntityRenderMatrix, transform.getShipToWorldRotation());
                renderingLight = renderObject.blockEntityLight(level, i, blockEntity);
                renderingLightPos = pos;
                renderingBlockEntity = blockEntity;
                try {
                    dispatcher.render(blockEntity, partialTick, poseStack, bufferSource);
                } finally {
                    renderingBlockEntity = null;
                    renderingLightPos = null;
                }
                poseStack.popPose();
            }
        }
    }

    private static BlockEntity renderingBlockEntity;
    private static BlockPos renderingLightPos;
    private static int renderingLight;

    public static boolean isRenderingInRange(final BlockEntity blockEntity) {
        return blockEntity == renderingBlockEntity;
    }

    public static int takeRenderingLight(final BlockPos pos) {
        final BlockPos expected = renderingLightPos;
        if (expected == null || !expected.equals(pos)) {
            return -1;
        }
        renderingLightPos = null;
        return renderingLight;
    }

    public static Vec3 blockEntityCamera(final ShipTransform transform, final Vec3 camera) {
        final Vector3d local = new Vector3d();
        cameraInShip(transform, camera.x, camera.y, camera.z, local);
        return VectorConversionsMCKt.toMinecraft(local);
    }

    public static Vec3 blockEntityView(final Vec3 local, final BlockPos pos, final Vector3dc scale) {
        if (scale.x() == 1.0 && scale.y() == 1.0 && scale.z() == 1.0) return local;
        final Vec3 center = pos.getCenter();
        return local.subtract(center).multiply(scale.x(), scale.y(), scale.z()).add(center);
    }

    public void freeAll() {
        NativeShipPieces.release();
        ShipMaskTarget.clearPool();
        freeShipMeshes();
        shaderCache.clear();
        compiler.close();
        animatedSpriteIndex = null;
        ShipLayerArena.deleteSharedIndexBuffer();
        VsDynamicLight.deleteStorages();
    }

    public void releaseLevel(final ClientLevel level) {
        ShipMaskTarget.clearPool();
        DistantShips.releaseLevel(level);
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
        translucentShips.clear();
        ShipMaterialUniforms.release();
        fallbackTransformStorage.delete();
        renderingBlockEntity = null;
        renderingLightPos = null;
        preparedFrameToken = -1;
        shipFogFrameToken = -1;
        preparedView = null;
        currentLevel = null;
        lastLightPopulationGameTime = Long.MIN_VALUE;
    }
}
