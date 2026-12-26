package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkUpdateType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import me.jellysquid.mods.sodium.client.render.chunk.lists.VisibleChunkCollector;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Matrix4dc;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.sodium.ShipSectionCache;
import org.valkyrienskies.mod.compat.sodium.ShipSectionCandidate;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.VisibleChunkCollectorDuck;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.RenderSectionManagerDuck;

/**
 * Hi! Not many people read Valkyrien Skies' code, and even fewer will read this particular file. If you're
 * here because you're contributing to VS, thank you so much! This is complex stuff, and your work is appreciated by
 * all of our users.
 * <p>
 * If you're here because you develop a competitor mod, we can't stop you from using this code - but at least have
 * the decency to give credit to us, the original authors, and abide by the terms of our open source license. Don't
 * pretend that you wrote this code. That's not cool.
 *
 * @author Rubydesic
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class MixinRenderSectionManager implements RenderSectionManagerDuck {

    @Unique
    private WeakHashMap<ClientShip, SortedRenderLists> shipRenderLists = new WeakHashMap<>();

    @Unique
    private boolean vs$nestedView;

    @Unique
    private final WeakHashMap<ClientShip, ShipSectionCache> vs$shipSectionCaches = new WeakHashMap<>();

    @Unique
    private boolean vs$shipRenderListsDirty = true;

    @Unique
    private int vs$shipSectionCacheGeneration = 1;

    @Unique
    private static final int WHOLE_SHIP_SECTIONS = 16;

    @Unique
    private int vs$lastShipRenderListFrame = Integer.MIN_VALUE;

    @Unique
    private final LongOpenHashSet vs$visibleShipSections = new LongOpenHashSet();

    /** Ships in view with every section of theirs, not in {@link #vs$visibleShipSections} yet; see vs$isShipChunkVisible. */
    @Unique
    private final ArrayList<List<ShipSectionCandidate>> vs$wholeShipsVisible = new ArrayList<>();

    @Override
    public void vs$renderNestedShipView(final Runnable draw) {
        final var outer = shipRenderLists;
        final int outerFrame = vs$lastShipRenderListFrame;
        final boolean wasNested = vs$nestedView;
        shipRenderLists = new WeakHashMap<>();
        vs$lastShipRenderListFrame = Integer.MIN_VALUE;
        vs$nestedView = true;
        try {
            draw.run();
        } finally {
            shipRenderLists = outer;
            vs$lastShipRenderListFrame = outerFrame;
            vs$nestedView = wasNested;
        }
    }

    @Override
    public WeakHashMap<ClientShip, SortedRenderLists> vs_getShipRenderLists() {
        return shipRenderLists;
    }

    @Override
    public boolean vs$hasWorldGeometry(final int x, final int y, final int z) {
        final RenderSection section = getRenderSection(x, y, z);
        return section != null && section.getFlags() != 0;
    }

    @Override
    public boolean vs$isShipChunkVisible(final int x, final int y, final int z) {
        // Filled in for whoever asks first. Most frames nobody does, and it is a hash insertion for every section in view.
        for (final List<ShipSectionCandidate> sections : vs$wholeShipsVisible) {
            for (final ShipSectionCandidate section : sections) {
                vs$visibleShipSections.add(SectionPos.asLong(section.x, section.y, section.z));
            }
        }
        vs$wholeShipsVisible.clear();
        return vs$visibleShipSections.contains(SectionPos.asLong(x, y, z));
    }

    @Override
    public void vs$markShipRenderListsDirty() {
        this.vs$shipRenderListsDirty = true;
        this.vs$shipSectionCacheGeneration++;
    }

    @Override
    public void vs$invalidateShipSectionCache(final ClientShip ship) {
        this.vs$shipSectionCaches.remove(ship);
    }

    @Shadow
    @Final
    private ClientLevel world;

    @Shadow
    private SortedRenderLists renderLists;

    @Shadow
    protected abstract RenderSection getRenderSection(int x, int y, int z);

    @Shadow
    private Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuildLists;

    @Shadow
    public abstract void tickVisibleRenders();

    @Inject(at = @At("TAIL"), method = "createTerrainRenderList")
    private void afterIterateChunks(final Camera camera, final Viewport viewport, final int frame,
        final boolean spectator, final CallbackInfo ci) {
        this.vs$updateShipRenderLists(camera, viewport, frame, spectator);
    }

    @Override
    public void vs$updateShipRenderLists(final Camera camera, final Viewport viewport, final int frame,
        final boolean spectator) {
        if (this.vs$lastShipRenderListFrame == frame) {
            return;
        }
        this.vs$lastShipRenderListFrame = frame;

        final Minecraft minecraft = Minecraft.getInstance();
        final ProfilerFiller profiler = minecraft.getProfiler();
        profiler.push("vs_ship_render_lists");
        try {
            final Iterable<ClientShip> loadedShips = VSGameUtilsKt.getShipObjectWorld(minecraft).getLoadedShips();
            shipRenderLists.clear();
            if (!vs$nestedView) {
                vs$visibleShipSections.clear();
                vs$wholeShipsVisible.clear();
            }
            boolean mergedRebuilds = false;

            final boolean shadersActive = LoadedMods.getIris() && IrisCompat.isIrisShaderActive();
            final AABBd imageBounds = new AABBd();
            final Predicate<AABBd> visible = box -> vs$isAabbVisible(viewport, box);
            for (final ClientShip ship : loadedShips) {
                final boolean useTerrainPath = ShipRendererKt.getUsesTerrainChunkRenderer(ship)
                    || (shadersActive && ShipRendererKt.getUsesBatchedRenderer(ship));
                if (!useTerrainPath) {
                    continue;
                }
                final AABBdc shipAabb = ship.getRenderAABB();
                final var pieces = NativeShipPieces.pieces(minecraft.level, ship.getId());
                if (pieces.isEmpty() && (shipAabb == null || !vs$isAabbVisible(viewport, shipAabb))) {
                    continue;
                }

                final VisibleChunkCollector collector = new VisibleChunkCollector(frame);
                if (vs$nestedView) ((VisibleChunkCollectorDuck) collector).vs$useViewLocalLists();
                final Matrix4dc shipToWorld = ship.getRenderTransform().getShipToWorld();
                final AABBd tempAabb = new AABBd();
                // A section's world box, for a ship drawn whole: every one of its sections has the same half extents.
                final double half = 8.1;
                final double halfX = half * (Math.abs(shipToWorld.m00()) + Math.abs(shipToWorld.m10()) + Math.abs(shipToWorld.m20()));
                final double halfY = half * (Math.abs(shipToWorld.m01()) + Math.abs(shipToWorld.m11()) + Math.abs(shipToWorld.m21()));
                final double halfZ = half * (Math.abs(shipToWorld.m02()) + Math.abs(shipToWorld.m12()) + Math.abs(shipToWorld.m22()));
                int visibleSectionCount = 0;

                final var candidates = this.vs$getShipSectionCache(ship, frame).sections;
                // A ship of a few sections is drawn whole when any of it is in view: finding out which of them are costs
                // more than drawing them.
                final boolean whole = pieces.isEmpty() && candidates.size() <= WHOLE_SHIP_SECTIONS;
                if (whole && !vs$nestedView) vs$wholeShipsVisible.add(candidates);
                for (final ShipSectionCandidate candidate : candidates) {
                    if (whole) {
                        // Seen above, by the ship's own box.
                    } else if (pieces.isEmpty()) {
                        final double x = (candidate.x << 4) + 7.5, y = (candidate.y << 4) + 7.5, z = (candidate.z << 4) + 7.5;
                        if (!vs$isBoxVisible(viewport,
                            shipToWorld.m00() * x + shipToWorld.m10() * y + shipToWorld.m20() * z + shipToWorld.m30(),
                            shipToWorld.m01() * x + shipToWorld.m11() * y + shipToWorld.m21() * z + shipToWorld.m31(),
                            shipToWorld.m02() * x + shipToWorld.m12() * y + shipToWorld.m22() * z + shipToWorld.m32(),
                            halfX, halfY, halfZ)) continue;
                    } else if (!vs$isPieceSectionVisible(visible, pieces, tempAabb, imageBounds, candidate.x, candidate.y, candidate.z)) {
                        continue;
                    }
                    if (!whole && !vs$nestedView) vs$visibleShipSections.add(SectionPos.asLong(candidate.x, candidate.y, candidate.z));

                    final RenderSection section = candidate.section;

                    if (section == null) {
                        continue;
                    }

                    collector.visit(section, true);
                    visibleSectionCount++;
                }

                if (visibleSectionCount == 0) {
                    continue;
                }

                shipRenderLists.put(ship, collector.createRenderLists());

                mergedRebuilds |= this.vs$mergeRebuilds(collector);
            }
            mergedRebuilds |= this.vs$requeuePortraitShips(frame);
            if (mergedRebuilds) {
                this.rebuildLists.forEach(
                    (type, rebuildLists) -> {
                        final List<RenderSection> rebuildSorted = new ArrayList<>(rebuildLists);
                        rebuildSorted.sort(Comparator.comparingDouble(section -> section.getSquaredDistance(camera.getBlockPosition())));
                        rebuildLists.clear();
                        rebuildLists.addAll(rebuildSorted);
                    }
                );
            }

            this.vs$shipRenderListsDirty = false;
        } finally {
            profiler.pop();
        }
    }

    @Override
    public SortedRenderLists vs$createShipPortraitLists(final ClientShip ship) {
        // Any frame number works for a list nothing else reads; the view-local lists only need one to reset
        // against. The frame's last value keeps the section cache's own bookkeeping consistent.
        final int frame = this.vs$lastShipRenderListFrame == Integer.MIN_VALUE ? 0 : this.vs$lastShipRenderListFrame;
        final VisibleChunkCollector collector = new VisibleChunkCollector(frame);
        // View-local, as for a nested view: the region-owned lists belong to the frame being drawn, and
        // visiting into them would reset or duplicate the world's sections.
        ((VisibleChunkCollectorDuck) collector).vs$useViewLocalLists();
        int visited = 0;
        for (final ShipSectionCandidate candidate : this.vs$getShipSectionCache(ship, frame).sections) {
            if (candidate.section == null) continue;
            collector.visit(candidate.section, true);
            visited++;
        }
        // A ship the world camera has never seen was never queued for meshing — only the visible-ship pass
        // above merges ship sections into the rebuild lists — so its portrait would stay empty. Queue what it
        // still needs now, and keep queuing it on later frames until nothing is pending: Sodium replaces the
        // rebuild lists whenever the graph updates, which can drop what was merged here.
        if (this.vs$mergeRebuilds(collector)) {
            this.vs$portraitShips.put(ship, Boolean.TRUE);
        }
        return visited == 0 ? null : collector.createRenderLists();
    }

    /** Ships a portrait asked for whose sections were still waiting to be meshed; see vs$createShipPortraitLists. */
    @Unique
    private final WeakHashMap<ClientShip, Boolean> vs$portraitShips = new WeakHashMap<>();

    /** Adds a collector's pending sections to the manager's rebuild lists. True if it had any. */
    @Unique
    private boolean vs$mergeRebuilds(final VisibleChunkCollector collector) {
        boolean merged = false;
        for (final var entry : collector.getRebuildLists().entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            this.rebuildLists.get(entry.getKey()).addAll(entry.getValue());
            merged = true;
        }
        return merged;
    }

    /** Re-queues the pending sections of portrait ships the visible-ship pass did not reach this frame. */
    @Unique
    private boolean vs$requeuePortraitShips(final int frame) {
        boolean merged = false;
        final var it = this.vs$portraitShips.keySet().iterator();
        while (it.hasNext()) {
            final ClientShip ship = it.next();
            if (shipRenderLists.containsKey(ship)) continue;
            final VisibleChunkCollector collector = new VisibleChunkCollector(frame);
            ((VisibleChunkCollectorDuck) collector).vs$useViewLocalLists();
            for (final ShipSectionCandidate candidate : this.vs$getShipSectionCache(ship, frame).sections) {
                if (candidate.section != null) collector.visit(candidate.section, true);
            }
            if (this.vs$mergeRebuilds(collector)) {
                merged = true;
            } else {
                it.remove();
            }
        }
        return merged;
    }

    @Unique
    private ShipSectionCache vs$getShipSectionCache(final ClientShip ship, final int frame) {
        final ShipSectionCache cached = this.vs$shipSectionCaches.get(ship);
        final int activeChunkCount = ship.getActiveChunksSet().getSize();
        if (
            cached != null
                && !this.vs$shipRenderListsDirty
                && cached.activeChunkCount == activeChunkCount
                && cached.dirtyGeneration == this.vs$shipSectionCacheGeneration
        ) {
            return cached;
        }

        final ArrayList<ShipSectionCandidate> sections = new ArrayList<>();
        ship.getActiveChunksSet().forEach((x, z) -> {
            final LevelChunk levelChunk = world.getChunk(x, z);
            for (int y = world.getMinSection(); y < world.getMaxSection(); y++) {
                final LevelChunkSection levelChunkSection = levelChunk.getSection(y - world.getMinSection());
                if (levelChunkSection.hasOnlyAir()) {
                    continue;
                }

                final RenderSection renderSection = getRenderSection(x, y, z);
                if (renderSection == null) {
                    continue;
                }

                sections.add(new ShipSectionCandidate(x, y, z, renderSection));
            }
        });

        final ShipSectionCache rebuilt = new ShipSectionCache(sections, activeChunkCount, this.vs$shipSectionCacheGeneration);
        this.vs$shipSectionCaches.put(ship, rebuilt);
        return rebuilt;
    }

    @Unique
    private static boolean vs$isPieceSectionVisible(Predicate<AABBd> visible, List<ShipPhysicalPiece> pieces,
        final AABBd tempAabb, final AABBd imageBounds, final int x, final int y, final int z) {
        tempAabb.setMin((x << 4) - 0.6, (y << 4) - 0.6, (z << 4) - 0.6);
        tempAabb.setMax((x << 4) + 15.6, (y << 4) + 15.6, (z << 4) + 15.6);
        return NativeShipPieces.sectionVisible(pieces, tempAabb, imageBounds, visible);
    }

    @Unique
    private static boolean vs$isAabbVisible(final Viewport viewport, final AABBdc aabb) {
        return vs$isBoxVisible(viewport, (aabb.minX() + aabb.maxX()) * 0.5, (aabb.minY() + aabb.maxY()) * 0.5,
            (aabb.minZ() + aabb.maxZ()) * 0.5, (aabb.maxX() - aabb.minX()) * 0.5, (aabb.maxY() - aabb.minY()) * 0.5,
            (aabb.maxZ() - aabb.minZ()) * 0.5);
    }

    @Unique
    private static boolean vs$isBoxVisible(final Viewport viewport, final double centerX, final double centerY,
        final double centerZ, final double halfX, final double halfY, final double halfZ) {
        final int x = Mth.floor(centerX);
        final int y = Mth.floor(centerY);
        final int z = Mth.floor(centerZ);
        final float extentX = (float) (halfX + Math.abs(centerX - x) + 1.0);
        final float extentY = (float) (halfY + Math.abs(centerY - y) + 1.0);
        final float extentZ = (float) (halfZ + Math.abs(centerZ - z) + 1.0);
        return viewport.isBoxVisible(x, y, z, extentX, extentY, extentZ);
    }

    @WrapMethod(method = "tickVisibleRenders")
    private void tickVisibleShipRenders(Operation<Void> original) {
        original.call();

        SortedRenderLists trueRenderLists = renderLists;

        for (final SortedRenderLists currentShipRenderLists : shipRenderLists.values()) {
            renderLists = currentShipRenderLists;
            original.call();
        }

        renderLists = trueRenderLists;
    }

    @Inject(at = @At("TAIL"), method = "resetRenderLists")
    private void afterResetLists(final CallbackInfo ci) {
        shipRenderLists.clear();
        vs$shipSectionCaches.clear();
        vs$visibleShipSections.clear();
        vs$wholeShipsVisible.clear();
        vs$shipRenderListsDirty = true;
    }
}
