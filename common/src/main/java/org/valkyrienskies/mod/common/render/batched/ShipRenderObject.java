package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Matrix4dc;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.flywheel.FlywheelCompat;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipEmitterList;
import org.valkyrienskies.mod.mixinducks.client.render.BlockEntityRenderDispatcherDuck;

public final class ShipRenderObject implements BatchedShipDrawable {

    private static final double[] NO_EMITTERS = new double[0];
    private static final int MAX_SECTIONS_PER_FRAME = 32;

    public final ClientShip ship;

    private ShipMesh mesh = null;
    private boolean meshEmpty = true;
    boolean drawnFar;

    // Locked on initial build until the ship loses all active chunks or is closed.
    private int refX, refY, refZ;
    private boolean refInitialized = false;

    private final LongOpenHashSet knownActiveChunks = new LongOpenHashSet();
    private final LongOpenHashSet dirtySections = new LongOpenHashSet();
    private final LongOpenHashSet pendingRelightSections = new LongOpenHashSet();
    // Sections built at least once; the mesh keeps drawing them while a rebuild is pending
    private final LongOpenHashSet compiledSections = new LongOpenHashSet();
    private final LongOpenHashSet biomeDirtyScratch = new LongOpenHashSet();
    private final LongOpenHashSet currentChunksScratch = new LongOpenHashSet();

    private boolean hasBlockDirty = false;
    private long lastActiveChunkSignature = Long.MIN_VALUE;
    private int lastActiveChunkCount = -1;
    private long lastChunkPollGameTime = Long.MIN_VALUE;
    private boolean built = false;
    private final ShipBiomeTintCache biomeTints = new ShipBiomeTintCache();
    private long lastBiomeTick = Long.MIN_VALUE;

    private static final int RELIGHT_SETTLE_QUIET_TICKS = 3;
    private static final long RELIGHT_SETTLE_MAX_DELAY_TICKS = 200L; // ~10s cap for slow mass-spawn propagation
    private boolean relightRemeshArmed = false;
    private int relightQuietTicks = 0;
    private long relightLastTick = Long.MIN_VALUE;
    private long relightDeadlineTick = Long.MIN_VALUE;

    private double[] cachedShipyardEmitters = NO_EMITTERS;
    private volatile boolean emittersDirty = true;

    private final List<BlockEntity> blockEntities = new ArrayList<>();
    private boolean blockEntitiesDirty = true;

    private BlockEntityRenderer<?>[] blockEntityRenderers = new BlockEntityRenderer<?>[0];
    private Object blockEntityRenderersSource;
    private boolean blockEntityRenderersDirty = true;
    private int[] blockEntityLight = new int[0];
    private volatile boolean blockEntityLightDirty = true;
    private long blockEntityLightGameTime = Long.MIN_VALUE;

    public ShipRenderObject(final ClientShip ship) {
        this.ship = ship;
    }

    @Override
    public ShipMesh getMesh() {
        return mesh;
    }

    public boolean isSectionCompiled(final long section) {
        return built && compiledSections.contains(section);
    }

    @Override
    public boolean isEmpty() {
        return meshEmpty;
    }

    public boolean isBuilt() {
        return built;
    }

    @Override
    public Vector3dc renderPosition() {
        return ship.getRenderTransform().getPosition();
    }

    @Override
    public Quaterniondc renderRotation() {
        return ship.getRenderTransform().getRotation();
    }

    @Override
    public Vector3dc renderScaling() {
        return ship.getRenderTransform().getScaling();
    }

    @Override
    public Vector3dc renderPositionInModel() {
        return ship.getRenderTransform().getPositionInModel();
    }

    @Override
    public Matrix4dc renderShipToWorld() {
        return ship.getRenderTransform().getShipToWorld();
    }

    @Override
    public AABBdc renderWorldAABB() {
        return ship.getRenderAABB();
    }

    public double[] getShipyardEmitters(final ClientLevel level) {
        if (emittersDirty) {
            if (ship.getShipAABB() == null) {
                return NO_EMITTERS;
            }
            emittersDirty = false;
            cachedShipyardEmitters = VsShipEmitterList.scanShipEmitters(level, ship);
        }
        return cachedShipyardEmitters;
    }

    public void invalidateBlockEntities() {
        blockEntitiesDirty = true;
    }

    public List<BlockEntity> getBlockEntities(final ClientLevel level) {
        return getBlockEntities(level.getChunkSource());
    }

    List<BlockEntity> getBlockEntities(final ChunkSource chunks) {
        if (blockEntitiesDirty) {
            blockEntities.clear();
            final boolean flywheel = LoadedMods.getFlywheel() == LoadedMods.FlywheelVersion.V1;
            ship.getActiveChunksSet().forEach((x, z) -> {
                final LevelChunk chunk = chunks.getChunkNow(x, z);
                if (chunk == null) return;
                for (final BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                    if (flywheel && FlywheelCompat.INSTANCE.tryAddBlockEntity(blockEntity)) {
                        continue;
                    }
                    blockEntities.add(blockEntity);
                }
            });
            blockEntitiesDirty = false;
            blockEntityRenderersDirty = true;
            blockEntityLightDirty = true;
        }
        return blockEntities;
    }

    @SuppressWarnings("unchecked")
    BlockEntityRenderer<BlockEntity>[] blockEntityRenderers(final BlockEntityRenderDispatcher dispatcher) {
        final Object source = ((BlockEntityRenderDispatcherDuck) dispatcher).vs$renderers();
        if (blockEntityRenderersDirty || source != blockEntityRenderersSource
            || blockEntityRenderers.length != blockEntities.size()) {
            blockEntityRenderersDirty = false;
            blockEntityRenderersSource = source;
            if (blockEntityRenderers.length != blockEntities.size()) {
                blockEntityRenderers = new BlockEntityRenderer<?>[blockEntities.size()];
            }
            for (int i = 0; i < blockEntityRenderers.length; i++) {
                blockEntityRenderers[i] = dispatcher.getRenderer(blockEntities.get(i));
            }
        }
        return (BlockEntityRenderer<BlockEntity>[]) blockEntityRenderers;
    }

    int blockEntityLight(final ClientLevel level, final int index, final BlockEntity blockEntity) {
        final long gameTime = level.getGameTime();
        if (blockEntityLightDirty || gameTime != blockEntityLightGameTime
            || blockEntityLight.length != blockEntities.size()) {
            blockEntityLightDirty = false;
            blockEntityLightGameTime = gameTime;
            if (blockEntityLight.length != blockEntities.size()) {
                blockEntityLight = new int[blockEntities.size()];
            }
            Arrays.fill(blockEntityLight, -1);
        }
        int light = blockEntityLight[index];
        if (light == -1) {
            light = LevelRenderer.getLightColor(level, blockEntity.getBlockPos());
            blockEntityLight[index] = light;
        }
        return light;
    }

    public void markSectionDirty(final int sx, final int sy, final int sz) {
        synchronized (dirtySections) {
            dirtySections.add(SectionPos.asLong(sx, sy, sz));
        }
        hasBlockDirty = true;
        blockEntitiesDirty = true;
        emittersDirty = true;
        blockEntityLightDirty = true;
    }

    /** Like {@link #markSectionDirty} for a light-only change: emitters and block entities stay valid. */
    public void markSectionLightDirty(final int sx, final int sy, final int sz) {
        synchronized (dirtySections) {
            dirtySections.add(SectionPos.asLong(sx, sy, sz));
        }
        blockEntityLightDirty = true;
    }

    public void ensureCompiled(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final AnimatedSpriteIndex spriteIndex) {

        final long gameTime = level.getGameTime();
        if (built && VSGameConfig.CLIENT.getDynamicShipBiomeTinting() && lastBiomeTick != gameTime) {
            lastBiomeTick = gameTime;
            biomeDirtyScratch.clear();
            if (biomeTints.collectChangedSections(level, ship, biomeDirtyScratch)) {
                synchronized (dirtySections) {
                    dirtySections.addAll(biomeDirtyScratch);
                }
            }
        }

        boolean structuralChange = false;
        if (!built || gameTime != lastChunkPollGameTime) {
            lastChunkPollGameTime = gameTime;
            final long[] signature = {0L};
            final int[] count = {0};
            ship.getActiveChunksSet().forEach((x, z) -> {
                final long key = ChunkPos.asLong(x, z);
                count[0]++;
                signature[0] += key * 0x9E3779B97F4A7C15L;
                signature[0] ^= Long.rotateLeft(key, 32);
            });
            structuralChange =
                !built || count[0] != lastActiveChunkCount || signature[0] != lastActiveChunkSignature;
            if (structuralChange) {
                lastActiveChunkSignature = signature[0];
                lastActiveChunkCount = count[0];
            }
        }

        if (structuralChange) {
            if (!built) {
                initialBuild(level, dispatcher, compiler, spriteIndex);
                synchronized (dirtySections) {
                    dirtySections.clear();
                }
                hasBlockDirty = false;
                built = true;
                blockEntitiesDirty = true;
                emittersDirty = true;
                relightRemeshArmed = !pendingRelightSections.isEmpty();
                relightQuietTicks = 0;
                relightDeadlineTick = gameTime + RELIGHT_SETTLE_MAX_DELAY_TICKS;
                return;
            } else {
                applyActiveChunkDiff(level, gameTime);
            }
        }

        if (relightRemeshArmed) {
            if (gameTime != relightLastTick) {
                relightLastTick = gameTime;
                if (level.getLightEngine().hasLightWork()) {
                    relightQuietTicks = 0;
                } else {
                    relightQuietTicks++;
                }
            }
            if (relightQuietTicks >= RELIGHT_SETTLE_QUIET_TICKS || gameTime >= relightDeadlineTick) {
                synchronized (dirtySections) {
                    dirtySections.addAll(pendingRelightSections);
                }
                pendingRelightSections.clear();
                relightRemeshArmed = false;
            }
        }

        final boolean hasDirty;
        synchronized (dirtySections) {
            hasDirty = !dirtySections.isEmpty();
        }
        if (!hasDirty) {
            return;
        }
        final boolean showing = !meshEmpty;

        final LongList batch;
        synchronized (dirtySections) {
            if (showing) {
                batch = new LongArrayList(MAX_SECTIONS_PER_FRAME);
                final var it = dirtySections.iterator();
                while (it.hasNext() && batch.size() < MAX_SECTIONS_PER_FRAME) {
                    batch.add(it.nextLong());
                    it.remove();
                }
            } else {
                batch = new LongArrayList(dirtySections);
                dirtySections.clear();
            }
        }
        partialRemesh(level, dispatcher, compiler, spriteIndex, batch);
        if (hasBlockDirty) {
            hasBlockDirty = false;
            blockEntitiesDirty = true;
        }
    }

    private void initialBuild(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final AnimatedSpriteIndex spriteIndex) {
        if (mesh != null) {
            mesh.close();
            mesh = null;
        }
        biomeTints.clear();
        knownActiveChunks.clear();
        pendingRelightSections.clear();
        compiledSections.clear();

        final LongList sectionPositions = new LongArrayList();
        final int[] minChunk = {Integer.MAX_VALUE, Integer.MAX_VALUE};
        ship.getActiveChunksSet().forEach((x, z) -> {
            knownActiveChunks.add(ChunkPos.asLong(x, z));
            minChunk[0] = Math.min(minChunk[0], x);
            minChunk[1] = Math.min(minChunk[1], z);
            final LevelChunk chunk = level.getChunk(x, z);
            for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
                final LevelChunkSection sec = chunk.getSection(level.getSectionIndexFromSectionY(y));
                if (!sec.hasOnlyAir()) {
                    final long secPos = SectionPos.asLong(x, y, z);
                    sectionPositions.add(secPos);
                    pendingRelightSections.add(secPos);
                }
            }
        });
        if (minChunk[0] != Integer.MAX_VALUE) {
            refX = minChunk[0] << 4;
            refY = level.getMinBuildHeight();
            refZ = minChunk[1] << 4;
            refInitialized = true;
            mesh = new ShipMesh(refX, refY, refZ);
            if (!sectionPositions.isEmpty()) {
                compiler.compileSectionsIntoMesh(level, dispatcher, ship, biomeTints, sectionPositions,
                    mesh, spriteIndex);
                compiledSections.addAll(sectionPositions);
            }
        } else {
            refInitialized = false;
        }
        meshEmpty = mesh == null || mesh.isEmpty();
    }

    private void applyActiveChunkDiff(final ClientLevel level, final long gameTime) {
        currentChunksScratch.clear();
        final int[] minChunk = {Integer.MAX_VALUE, Integer.MAX_VALUE};
        ship.getActiveChunksSet().forEach((x, z) -> {
            currentChunksScratch.add(ChunkPos.asLong(x, z));
            minChunk[0] = Math.min(minChunk[0], x);
            minChunk[1] = Math.min(minChunk[1], z);
        });

        if (currentChunksScratch.isEmpty()) {
            if (mesh != null) {
                mesh.close();
                mesh = null;
            }
            biomeTints.clear();
            knownActiveChunks.clear();
            pendingRelightSections.clear();
            compiledSections.clear();
            synchronized (dirtySections) {
                dirtySections.clear();
            }
            refInitialized = false;
            built = false;
            meshEmpty = true;
            relightRemeshArmed = false;
            blockEntitiesDirty = true;
            emittersDirty = true;
            return;
        }

        if (!refInitialized || mesh == null) {
            refX = minChunk[0] << 4;
            refY = level.getMinBuildHeight();
            refZ = minChunk[1] << 4;
            refInitialized = true;
            mesh = new ShipMesh(refX, refY, refZ);
        }

        final int minSecY = level.getMinSection();
        final int maxSecY = level.getMaxSection();

        final var knownIt = knownActiveChunks.iterator();
        while (knownIt.hasNext()) {
            final long chunkKey = knownIt.nextLong();
            if (currentChunksScratch.contains(chunkKey)) {
                continue;
            }
            final int cx = ChunkPos.getX(chunkKey);
            final int cz = ChunkPos.getZ(chunkKey);
            for (int sy = minSecY; sy < maxSecY; sy++) {
                final long secPos = SectionPos.asLong(cx, sy, cz);
                mesh.removeSection(secPos);
                biomeTints.clearSection(secPos);
                pendingRelightSections.remove(secPos);
                compiledSections.remove(secPos);
                markNeighborIfPresent(cx - 1, sy, cz);
                markNeighborIfPresent(cx + 1, sy, cz);
                markNeighborIfPresent(cx, sy, cz - 1);
                markNeighborIfPresent(cx, sy, cz + 1);
            }
        }

        boolean anyAdded = false;
        final var curIt = currentChunksScratch.iterator();
        while (curIt.hasNext()) {
            final long chunkKey = curIt.nextLong();
            if (knownActiveChunks.contains(chunkKey)) {
                continue;
            }
            anyAdded = true;
            final int cx = ChunkPos.getX(chunkKey);
            final int cz = ChunkPos.getZ(chunkKey);
            final LevelChunk chunk = level.getChunk(cx, cz);
            for (int sy = minSecY; sy < maxSecY; sy++) {
                final LevelChunkSection sec = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                if (!sec.hasOnlyAir()) {
                    final long secPos = SectionPos.asLong(cx, sy, cz);
                    synchronized (dirtySections) {
                        dirtySections.add(secPos);
                    }
                    pendingRelightSections.add(secPos);
                    markNeighborIfInSet(currentChunksScratch, cx - 1, sy, cz);
                    markNeighborIfInSet(currentChunksScratch, cx + 1, sy, cz);
                    markNeighborIfInSet(currentChunksScratch, cx, sy, cz - 1);
                    markNeighborIfInSet(currentChunksScratch, cx, sy, cz + 1);
                    if (sy > minSecY) markNeighborIfInSet(currentChunksScratch, cx, sy - 1, cz);
                    if (sy + 1 < maxSecY) markNeighborIfInSet(currentChunksScratch, cx, sy + 1, cz);
                }
            }
        }

        knownActiveChunks.clear();
        knownActiveChunks.addAll(currentChunksScratch);
        meshEmpty = mesh.isEmpty();
        hasBlockDirty = true;
        blockEntitiesDirty = true;
        emittersDirty = true;

        if (anyAdded) {
            relightRemeshArmed = true;
            relightQuietTicks = 0;
            relightDeadlineTick = gameTime + RELIGHT_SETTLE_MAX_DELAY_TICKS;
        }
    }

    private void markNeighborIfPresent(final int cx, final int sy, final int cz) {
        final long nPos = SectionPos.asLong(cx, sy, cz);
        if (mesh != null && mesh.hasSection(nPos)) {
            synchronized (dirtySections) {
                dirtySections.add(nPos);
            }
        }
    }

    private void markNeighborIfInSet(final LongOpenHashSet chunks, final int cx, final int sy, final int cz) {
        if (chunks.contains(ChunkPos.asLong(cx, cz))) {
            synchronized (dirtySections) {
                dirtySections.add(SectionPos.asLong(cx, sy, cz));
            }
        }
    }

    private void partialRemesh(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final AnimatedSpriteIndex spriteIndex, final LongList batch) {
        if (mesh == null) {
            return;
        }
        final LongList sectionPositions = new LongArrayList(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            final long secPos = batch.getLong(i);
            final int y = SectionPos.y(secPos);
            if (y < level.getMinSection() || y >= level.getMaxSection()
                || !ship.getActiveChunksSet().contains(SectionPos.x(secPos), SectionPos.z(secPos))) {
                continue;
            }
            sectionPositions.add(secPos);
        }
        if (sectionPositions.isEmpty()) {
            return;
        }
        compiler.compileSectionsIntoMesh(level, dispatcher, ship, biomeTints, sectionPositions,
            mesh, spriteIndex);
        compiledSections.addAll(sectionPositions);
        meshEmpty = mesh.isEmpty();
    }

    @Override
    public void close() {
        biomeTints.clear();
        knownActiveChunks.clear();
        pendingRelightSections.clear();
        compiledSections.clear();
        if (mesh != null) {
            mesh.close();
            mesh = null;
        }
        meshEmpty = true;
        refInitialized = false;
        built = false;
    }
}
