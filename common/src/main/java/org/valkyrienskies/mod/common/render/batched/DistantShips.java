package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.ConfigType;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots;
import org.valkyrienskies.mod.common.networking.DistantShipTransforms;
import org.valkyrienskies.mod.common.networking.PacketDistantShip;
import org.valkyrienskies.mod.common.networking.PacketDistantShipSections;
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms;
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips;
import org.valkyrienskies.mod.common.networking.PacketShipRenderDistance;
import org.valkyrienskies.mod.common.networking.VsMessages;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixinducks.client.render.LevelRendererVanillaDuck;

/**
 * Client side of distant ships: render-only copies of ships beyond the ship load distance, out to the player's view
 * distance (vanilla render distance or LOD distance, whichever is larger).
 *
 * <p>A copy is not drawn while its loaded ship draws. The server sends copies of loaded ships near the edge of the
 * load distance ahead of time, so when such a ship unloads its copy takes over in the same frame.
 *
 * <p>Everything here runs on the client thread. Packet handlers must hand their packets over to it.
 */
public final class DistantShips {

    private static final Logger LOGGER = LogManager.getLogger("Valkyrien Skies Distant Ships");

    private static final long REMOVE_GRACE_NANOS = 5_000_000_000L;
    private static final long OTHER_RENDERER_DELAY_NANOS = 1_000_000_000L;
    static final int MAX_SECTIONS_PER_FRAME = 16;
    static final long MAX_BUILD_NANOS_PER_FRAME = 2_000_000L;
    static final int OFFSCREEN_MAX_SECTIONS_PER_FRAME = 4;
    static final long OFFSCREEN_BUILD_NANOS_PER_FRAME = 1_000_000L;
    static final long SUPPRESSED_BUILD_NANOS_PER_FRAME = 500_000L;
    private static final long NANOS_PER_TICK = 50_000_000L;

    private static final class LevelState {
        final Long2ObjectOpenHashMap<DistantShipRenderObject> ships = new Long2ObjectOpenHashMap<>();
        final Long2LongOpenHashMap loadedSince = new Long2LongOpenHashMap();
        long cleanMeshVersion = Long.MIN_VALUE;
        boolean hasUnsuppressedWithSnapshot;

        void freeMeshes() {
            for (final DistantShipRenderObject ship : ships.values()) {
                ship.freeMesh();
            }
        }

        void close() {
            for (final DistantShipRenderObject ship : ships.values()) {
                ship.close();
            }
            ships.clear();
            loadedSince.clear();
        }
    }

    private static final class BuildCandidate {
        DistantShipRenderObject ship;
        boolean suppressed;
        boolean visible;
        boolean missingMesh;
        boolean inProgress;
        double distanceSq;
    }

    private static final Comparator<BuildCandidate> CANDIDATE_ORDER = (a, b) -> {
        int cmp = Boolean.compare(a.suppressed, b.suppressed);
        if (cmp != 0) return cmp;
        cmp = Boolean.compare(b.visible, a.visible);
        if (cmp != 0) return cmp;
        cmp = Boolean.compare(b.missingMesh, a.missingMesh);
        if (cmp != 0) return cmp;
        cmp = Boolean.compare(b.inProgress, a.inProgress);
        if (cmp != 0) return cmp;
        cmp = Double.compare(a.distanceSq, b.distanceSq);
        if (cmp != 0) return cmp;
        return Long.compare(a.ship.id, b.ship.id);
    };

    private static final IdentityHashMap<ClientLevel, LevelState> LEVELS = new IdentityHashMap<>();
    private static final DistantShipBlockView VIEW = new DistantShipBlockView();
    private static final ArrayList<BuildCandidate> BUILD_CANDIDATES = new ArrayList<>();
    private static final ArrayList<BuildCandidate> CANDIDATE_POOL = new ArrayList<>();

    private static long frame = 1;
    private static long loadedSincePruneTick = 0;
    private static long meshDirtyVersion = 1L;
    private static int lastBudgetFrameToken = Integer.MIN_VALUE;
    private static int frameSectionsRemaining;
    private static long frameNanosRemaining;
    private static int frameOffscreenSectionsRemaining;
    private static long frameOffscreenNanosRemaining;
    private static long frameSuppressedNanosRemaining;
    private static boolean frameBuiltAnySection;

    @FunctionalInterface
    interface RenderDistanceSender {
        void send(PacketShipRenderDistance packet);
    }

    private static RenderDistanceSender renderDistanceSender =
        packet -> VsMessages.INSTANCE.getSHIP_RENDER_DISTANCE().sendToServer(packet);

    private static int sentDistance = -1;
    private static boolean sentEnabled;
    private static String sentDimension;
    private static ClientLevel lastTickLevel;
    private static String lastTickDimension;
    private static volatile boolean viewDistanceDirty = true;

    static {
        VSGameEvents.INSTANCE.getConfigUpdated().on(entries -> {
            for (final VSGameEvents.ConfigUpdateEntry entry : entries) {
                if (entry.getConfigType() == ConfigType.CLIENT
                    && (entry.getName().equals("shipRenderDistance") || entry.getName().equals("renderDistantShips"))) {
                    markViewDistanceDirty();
                    return;
                }
            }
        });
    }

    private DistantShips() {
    }

    // region Packets

    public static void onShip(final PacketDistantShip packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        if (current == null) {
            return;
        }
        onShip(current, current.registryAccess().registryOrThrow(Registries.BIOME), packet);
    }

    static void onShip(final ClientLevel current, final Registry<Biome> biomes, final PacketDistantShip packet) {
        if (current == null || !packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips()) {
            return;
        }
        final double[] transform = packet.getTransform();
        if (transform.length < DistantShipTransforms.SIZE) {
            return;
        }
        if (packet.getRemainingParts() < 0) {
            return;
        }
        final long shipId = packet.getShipId();
        final DistantShipSnapshots.Decoded decoded = decode(shipId, packet.getSnapshot(), biomes);
        if (decoded == null) {
            final LevelState existing = stateFor(current, false);
            if (existing != null) {
                final DistantShipRenderObject old = existing.ships.get(shipId);
                if (old != null && !old.hasSnapshot()) {
                    existing.ships.remove(shipId, old);
                    old.close();
                }
            }
            return;
        }
        final LevelState state = stateFor(current, true);
        DistantShipRenderObject ship = state.ships.get(shipId);

        if (ship == null) {
            ship = new DistantShipRenderObject(shipId);
            state.ships.put(shipId, ship);
            ship.setTransform(transform, 0);
        } else {
            ship.blendTo(transform, 0, packet.getTransformIntervalTicks() * NANOS_PER_TICK);
        }
        ship.removeRequestedNanos = -1;
        ship.setSnapshot(packet.getRevision(), packet.getShipAABB(), decoded, packet.getRemainingParts());
        ship.updatePose(0);
        if (ship.hasSnapshot() && !ship.suppressed) {
            state.hasUnsuppressedWithSnapshot = true;
        }
    }

    private static DistantShipSnapshots.Decoded decode(final long shipId, final byte[] payload,
        final Registry<Biome> biomes) {
        final DistantShipSnapshots.Decoded decoded = new DistantShipSnapshots.Decoded(
            new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>());
        try {
            return DistantShipSnapshots.decode(payload, biomes, decoded) ? decoded : null;
        } catch (final RuntimeException e) {
            LOGGER.warn("Could not read the blocks of distant ship {}", shipId, e);
            return null;
        }
    }

    public static void onSections(final PacketDistantShipSections packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        if (current == null) {
            return;
        }
        onSections(current, current.registryAccess().registryOrThrow(Registries.BIOME), packet);
    }

    static void onSections(final ClientLevel current, final Registry<Biome> biomes,
        final PacketDistantShipSections packet) {
        if (!packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        final LevelState state = stateFor(current, false);
        final DistantShipRenderObject ship = state == null ? null : state.ships.get(packet.getShipId());
        if (ship == null) {
            return;
        }
        final boolean part = ship.isReceivingSnapshot();
        final boolean expected = part
            ? packet.getBaseRevision() == ship.revision() && packet.getRevision() == ship.revision()
            : ship.hasSnapshot() && packet.getBaseRevision() == ship.revision();
        if (!expected) {
            LOGGER.debug("Ignoring sections of distant ship {} for revision {}, it has {}",
                ship.id, packet.getBaseRevision(), ship.revision());
            return;
        }
        final DistantShipSnapshots.Decoded decoded = decode(ship.id, packet.getSections(), biomes);
        if (decoded == null) {
            if (part) {
                state.ships.remove(ship.id, ship);
                ship.close();
            }
            return;
        }
        if (part) {
            ship.addSnapshotPart(decoded);
            if (ship.hasSnapshot() && !ship.suppressed) {
                state.hasUnsuppressedWithSnapshot = true;
            }
        } else {
            ship.applySections(packet.getRevision(), packet.getShipAABB(), decoded, packet.getRemovedSections());
        }
    }

    static void putForTest(final ClientLevel level, final DistantShipRenderObject ship) {
        final LevelState state = stateFor(level, true);
        state.ships.put(ship.id, ship);
        if (ship.needsMesh()) {
            onShipMeshDirtied();
        }
        if (!ship.suppressed && ship.hasSnapshot()) {
            state.hasUnsuppressedWithSnapshot = true;
        }
    }

    static void onShipMeshDirtied() {
        meshDirtyVersion++;
    }

    public static void onTransforms(final PacketDistantShipTransforms packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        final LevelState state = current == null ? null : LEVELS.get(current);
        if (state == null || state.ships.isEmpty()
            || !packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        final long[] ids = packet.getShipIds();
        final double[] transforms = packet.getTransforms();
        final long blendNanos = packet.getIntervalTicks() * NANOS_PER_TICK;
        for (int i = 0; i < ids.length; i++) {
            final int offset = i * DistantShipTransforms.SIZE;
            if (offset + DistantShipTransforms.SIZE > transforms.length) {
                break;
            }
            final DistantShipRenderObject ship = state.ships.get(ids[i]);
            if (ship != null) {
                ship.blendTo(transforms, offset, blendNanos);
            }
        }
    }

    public static void onRemove(final PacketRemoveDistantShips packet) {
        final long now = System.nanoTime();
        for (final LevelState state : LEVELS.values()) {
            for (final long id : packet.getShipIds()) {
                final DistantShipRenderObject ship = state.ships.get(id);
                if (ship != null) {
                    if (!ship.hasSnapshot()) {
                        state.ships.remove(id, ship);
                        ship.close();
                    } else if (ship.removeRequestedNanos < 0) {
                        ship.removeRequestedNanos = now;
                    }
                }
            }
        }
    }

    // endregion

    /** Report the view distance to the server again on the next client tick. Safe to call from any thread. */
    public static void markViewDistanceDirty() {
        viewDistanceDirty = true;
    }

    static void setRenderDistanceSenderForTest(final RenderDistanceSender sender) {
        renderDistanceSender = sender != null
            ? sender
            : packet -> VsMessages.INSTANCE.getSHIP_RENDER_DISTANCE().sendToServer(packet);
    }

    static void resetForTest() {
        clear();
        meshDirtyVersion++;
        loadedSincePruneTick = 0;
        sentDistance = -1;
        sentEnabled = false;
        sentDimension = null;
        lastTickLevel = null;
        lastTickDimension = null;
        viewDistanceDirty = true;
        renderDistanceSender = packet -> VsMessages.INSTANCE.getSHIP_RENDER_DISTANCE().sendToServer(packet);
    }

    public static void tick(final Minecraft minecraft) {
        final ClientLevel current = minecraft.level;
        if (current == null || minecraft.getConnection() == null) {
            return;
        }
        viewDistanceDirty = false;
        final boolean enabled = VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips();
        if (!enabled && !LEVELS.isEmpty()) {
            clear();
        }
        final String dimension;
        if (current == lastTickLevel && lastTickDimension != null) {
            dimension = lastTickDimension;
        } else {
            dimension = VSGameUtilsKt.getDimensionId(current);
            lastTickLevel = current;
            lastTickDimension = dimension;
        }
        final int lodDistance = LodCompat.renderDistanceBlocks();
        final int distance = viewDistanceBlocks(minecraft, lodDistance);
        if (distance == sentDistance && enabled == sentEnabled && dimension.equals(sentDimension)) {
            return;
        }
        sentDistance = distance;
        sentEnabled = enabled;
        sentDimension = dimension;
        renderDistanceSender.send(new PacketShipRenderDistance(distance, enabled, dimension));
    }

    public static int viewDistanceBlocks(final Minecraft minecraft) {
        return viewDistanceBlocks(minecraft, LodCompat.renderDistanceBlocks());
    }

    private static int viewDistanceBlocks(final Minecraft minecraft, final int lodDistanceBlocks) {
        final var config = VSGameConfig.CLIENT.getDistantShips();
        if (config.getShipRenderDistance() > 0) {
            return config.getShipRenderDistance() * 16;
        }
        return Math.max(minecraft.options.getEffectiveRenderDistance() * 16, lodDistanceBlocks);
    }

    /** Squared distance from the camera to the furthest corner of any distant ship, for the projection's far plane. */
    public static double farthestCornerDistanceSq(final Vec3 camera) {
        final ClientLevel current = ShipRenderViews.getRenderLevel();
        final LevelState state = current == null ? null : LEVELS.get(current);
        if (state == null || state.ships.isEmpty() || !state.hasUnsuppressedWithSnapshot) {
            return 0.0;
        }
        final Integer limit = ShipRenderViews.shipRenderDistanceLimitBlocks();
        final double maxDistSq = limit != null ? (double) limit * limit : -1.0;
        double farthest = 0.0;
        for (final DistantShipRenderObject ship : state.ships.values()) {
            if (!ship.hasSnapshot() || ship.suppressed) {
                continue;
            }
            final AABBdc aabb = ship.renderWorldAABB();
            if (maxDistSq >= 0.0 && VSClientGameUtils.distanceToAabbSq(aabb, camera.x, camera.y, camera.z) > maxDistSq) {
                continue;
            }
            farthest = Math.max(farthest, VSClientGameUtils.farthestCornerDistanceSq(
                aabb, camera.x, camera.y, camera.z));
        }
        return farthest;
    }

    /**
     * Add the distant ships to draw this frame to {@code out}, building at most one mesh.
     *
     * @param loaded the batched renderer's loaded ships, by ship id
     */
    static void collect(final ClientLevel current, final Long2ObjectMap<ShipRenderObject> loaded,
        final List<BatchedShipDrawable> out) {
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips()) {
            if (!LEVELS.isEmpty()) {
                clear();
            }
            return;
        }
        final LevelState state = stateFor(current, false);
        if (state == null || (state.ships.isEmpty() && state.loadedSince.isEmpty())) {
            return;
        }
        final var loadedShips = VSGameUtilsKt.getShipObjectWorld(current).getLoadedShips();

        if (!state.ships.isEmpty()) {
            frame++;
            final long now = System.nanoTime();
            boolean anyUnsuppressedWithSnapshot = false;
            final var iterator = state.ships.long2ObjectEntrySet().iterator();
            while (iterator.hasNext()) {
                final DistantShipRenderObject ship = iterator.next().getValue();
                final long id = ship.id;
                final ShipRenderObject batched = loaded.get(id);
                final boolean loadedDraws;
                ClientShip loadedShip = null;
                if (batched != null) {
                    loadedDraws = !batched.isEmpty();
                    if (!loadedDraws && ship.removeRequestedNanos >= 0) {
                        loadedShip = loadedShips.getById(id);
                    }
                } else {
                    loadedShip = loadedShips.getById(id);
                    loadedDraws = loadedShipDraws(loadedShip, null, state.loadedSince, now);
                }
                ship.suppressed = loadedDraws;

                if (ship.removeRequestedNanos >= 0
                    && (loadedDraws || loadedShip == null || now - ship.removeRequestedNanos > REMOVE_GRACE_NANOS)) {
                    ship.close();
                    iterator.remove();
                    continue;
                }
                ship.updatePose(frame);
                if (loadedDraws) {
                    continue;
                }
                if (ship.hasSnapshot()) {
                    anyUnsuppressedWithSnapshot = true;
                }
                if (ship.getMesh() != null || ship.needsMesh()) {
                    out.add(ship);
                }
            }
            state.hasUnsuppressedWithSnapshot = anyUnsuppressedWithSnapshot;
        } else {
            state.hasUnsuppressedWithSnapshot = false;
        }
        if (!state.loadedSince.isEmpty() && (++loadedSincePruneTick & 31L) == 0L) {
            final var loadedIterator = state.loadedSince.keySet().iterator();
            while (loadedIterator.hasNext()) {
                if (loadedShips.getById(loadedIterator.nextLong()) == null) {
                    loadedIterator.remove();
                }
            }
        }
    }

    static boolean hasPendingMeshes(final ClientLevel current) {
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty() || state.cleanMeshVersion == meshDirtyVersion) {
            return false;
        }
        boolean anyNeedsMesh = false;
        for (final DistantShipRenderObject ship : state.ships.values()) {
            if (!ship.needsMesh()) {
                continue;
            }
            anyNeedsMesh = true;
            if (!ship.suppressed || ship.removeRequestedNanos < 0) {
                return true;
            }
        }
        if (!anyNeedsMesh) {
            state.cleanMeshVersion = meshDirtyVersion;
        }
        return false;
    }

    static void buildPendingMeshes(final ClientLevel current, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final AnimatedSpriteIndex spriteIndex,
        final Frustum frustum, final double camX, final double camY, final double camZ, final int frameToken) {
        if (frameToken == lastBudgetFrameToken && frameSectionsRemaining <= 0) {
            return;
        }
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty() || state.cleanMeshVersion == meshDirtyVersion) {
            return;
        }
        final Integer limit = ShipRenderViews.shipRenderDistanceLimitBlocks();
        final double maxDistSq = limit != null ? (double) limit * limit : -1.0;
        boolean anyNeedsMesh = false;
        boolean anyPending = false;
        for (final DistantShipRenderObject ship : state.ships.values()) {
            if (!ship.needsMesh()) {
                continue;
            }
            anyNeedsMesh = true;
            if ((!ship.suppressed || ship.removeRequestedNanos < 0)
                && (maxDistSq < 0.0
                    || VSClientGameUtils.distanceToAabbSq(ship.renderWorldAABB(), camX, camY, camZ) <= maxDistSq)) {
                anyPending = true;
                break;
            }
        }
        if (!anyNeedsMesh) {
            state.cleanMeshVersion = meshDirtyVersion;
        }
        if (!anyPending) {
            return;
        }
        final Predicate<AABBdc> visibleTest = aabb ->
            frustum == null || frustum.isVisible(VectorConversionsMCKt.toMinecraft(aabb));
        buildPendingMeshes(current, visibleTest, System::nanoTime,
            DistantShipRenderObject.compilerFor(dispatcher, compiler, VIEW, spriteIndex),
            camX, camY, camZ, frameToken);
    }

    static void buildPendingMeshes(final ClientLevel current, final Predicate<AABBdc> visibleTest,
        final LongSupplier nanoClock, final DistantShipRenderObject.SectionStepCompiler stepCompiler,
        final double camX, final double camY, final double camZ, final int frameToken) {
        if (frameToken != lastBudgetFrameToken) {
            lastBudgetFrameToken = frameToken;
            frameSectionsRemaining = MAX_SECTIONS_PER_FRAME;
            frameNanosRemaining = MAX_BUILD_NANOS_PER_FRAME;
            frameOffscreenSectionsRemaining = OFFSCREEN_MAX_SECTIONS_PER_FRAME;
            frameOffscreenNanosRemaining = OFFSCREEN_BUILD_NANOS_PER_FRAME;
            frameSuppressedNanosRemaining = SUPPRESSED_BUILD_NANOS_PER_FRAME;
            frameBuiltAnySection = false;
        }
        if (frameSectionsRemaining <= 0) {
            return;
        }
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty() || state.cleanMeshVersion == meshDirtyVersion) {
            return;
        }
        final Integer limit = ShipRenderViews.shipRenderDistanceLimitBlocks();
        final double maxDistSq = limit != null ? (double) limit * limit : -1.0;
        boolean anySkippedNeedsMesh = false;

        try {
            for (final DistantShipRenderObject ship : state.ships.values()) {
                if (!ship.needsMesh()) {
                    continue;
                }
                if (ship.suppressed && ship.removeRequestedNanos >= 0) {
                    anySkippedNeedsMesh = true;
                    continue;
                }
                final AABBdc worldAABB = ship.renderWorldAABB();
                final double distSq = VSClientGameUtils.distanceToAabbSq(worldAABB, camX, camY, camZ);
                if (maxDistSq >= 0.0 && distSq > maxDistSq) {
                    anySkippedNeedsMesh = true;
                    continue;
                }
                final BuildCandidate candidate = CANDIDATE_POOL.isEmpty()
                    ? new BuildCandidate()
                    : CANDIDATE_POOL.remove(CANDIDATE_POOL.size() - 1);
                candidate.ship = ship;
                candidate.suppressed = ship.suppressed;
                candidate.visible = visibleTest.test(worldAABB);
                candidate.missingMesh = ship.getMesh() == null;
                candidate.inProgress = ship.isBuildInProgress();
                candidate.distanceSq = distSq;
                BUILD_CANDIDATES.add(candidate);
            }
            if (BUILD_CANDIDATES.isEmpty()) {
                if (!anySkippedNeedsMesh) {
                    state.cleanMeshVersion = meshDirtyVersion;
                }
                return;
            }
            BUILD_CANDIDATES.sort(CANDIDATE_ORDER);

            for (int i = 0; i < BUILD_CANDIDATES.size(); i++) {
                final BuildCandidate candidate = BUILD_CANDIDATES.get(i);
                final boolean suppressed = candidate.suppressed;
                final boolean foreground = candidate.visible && !suppressed;
                final int maxSections = foreground
                    ? frameSectionsRemaining
                    : Math.min(frameSectionsRemaining, frameOffscreenSectionsRemaining);
                if (maxSections <= 0) {
                    break;
                }
                final long budgetNanos = foreground
                    ? frameNanosRemaining
                    : suppressed
                        ? Math.min(Math.min(frameNanosRemaining, frameOffscreenNanosRemaining), frameSuppressedNanosRemaining)
                        : Math.min(frameNanosRemaining, frameOffscreenNanosRemaining);
                final long passStart = nanoClock.getAsLong();
                final long deadline = passStart + budgetNanos;
                final boolean allowFirstOverBudget = !frameBuiltAnySection && (!suppressed || budgetNanos > 0);
                if (!allowFirstOverBudget && budgetNanos <= 0) {
                    break;
                }
                final int built = candidate.ship.buildMeshStep(
                    current, maxSections, deadline, allowFirstOverBudget, stepCompiler);
                final long elapsed = Math.max(0L, nanoClock.getAsLong() - passStart);
                frameNanosRemaining -= elapsed;
                frameSectionsRemaining -= built;
                if (!foreground) {
                    frameOffscreenNanosRemaining -= elapsed;
                    frameOffscreenSectionsRemaining -= built;
                }
                if (suppressed) {
                    frameSuppressedNanosRemaining -= elapsed;
                }
                if (built > 0) {
                    frameBuiltAnySection = true;
                }
            }
            if (!anySkippedNeedsMesh) {
                boolean anyRemaining = false;
                for (int i = 0; i < BUILD_CANDIDATES.size(); i++) {
                    if (BUILD_CANDIDATES.get(i).ship.needsMesh()) {
                        anyRemaining = true;
                        break;
                    }
                }
                if (!anyRemaining) {
                    state.cleanMeshVersion = meshDirtyVersion;
                }
            }
        } finally {
            for (int i = 0; i < BUILD_CANDIDATES.size(); i++) {
                final BuildCandidate candidate = BUILD_CANDIDATES.get(i);
                candidate.ship = null;
                CANDIDATE_POOL.add(candidate);
            }
            BUILD_CANDIDATES.clear();
        }
    }

    /** Whether the loaded counterpart of a distant ship is drawing, so the copy can step aside. */
    private static boolean loadedShipDraws(final ClientShip loadedShip, final ShipRenderObject batched,
        final Long2LongOpenHashMap loadedSince, final long now) {
        if (batched != null) {
            return !batched.isEmpty();
        }
        if (loadedShip == null || ShipRendererKt.getUsesBatchedRenderer(loadedShip)) {
            return false;
        }
        if (ShipRendererKt.getUsesTerrainChunkRenderer(loadedShip)) {
            if (Minecraft.getInstance().levelRenderer instanceof final LevelRendererVanillaDuck vanilla) {
                return vanilla.vs$hasCompiledShipGeometry(loadedShip);
            }
            if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
                return SodiumCompat.hasCompiledShipGeometry(loadedShip);
            }
        }
        final long id = loadedShip.getId();
        if (!loadedSince.containsKey(id)) {
            loadedSince.put(id, now);
        }
        return now - loadedSince.get(id) > OTHER_RENDERER_DELAY_NANOS;
    }

    private static LevelState stateFor(final ClientLevel target, final boolean create) {
        if (target == null) {
            return null;
        }
        LevelState state = LEVELS.get(target);
        if (state == null && create) {
            state = new LevelState();
            LEVELS.put(target, state);
        }
        return state;
    }

    static void releaseLevel(final ClientLevel target) {
        if (target == null) {
            return;
        }
        final LevelState removed = LEVELS.remove(target);
        if (removed != null) {
            removed.close();
        }
        if (target == lastTickLevel) {
            lastTickLevel = null;
            lastTickDimension = null;
        }
        sentDistance = -1;
        sentDimension = null;
        viewDistanceDirty = true;
    }

    /** Free the GPU meshes, keeping the blocks so they can be built again. */
    static void freeMeshes() {
        for (final LevelState state : LEVELS.values()) {
            state.freeMeshes();
        }
    }

    /** Drop all distant ships. Call on the client thread. */
    public static void clear() {
        for (final LevelState state : LEVELS.values()) {
            state.close();
        }
        LEVELS.clear();
        lastTickLevel = null;
        lastTickDimension = null;
        lastBudgetFrameToken = Integer.MIN_VALUE;
    }

    /** Forget what was sent to the server, so the next tick reports the view distance again. */
    public static void onDisconnect() {
        clear();
        sentDistance = -1;
        sentDimension = null;
        lastTickLevel = null;
        lastTickDimension = null;
        viewDistanceDirty = true;
    }
}
