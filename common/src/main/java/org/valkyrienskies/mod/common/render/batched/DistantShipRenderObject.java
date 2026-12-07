package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.biome.Biome;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots;
import org.valkyrienskies.mod.common.networking.DistantShipTransforms;

/**
 * A render-only copy of a ship beyond the ship load distance, built from a block snapshot the server sent.
 *
 * <p>The server sends a new transform every few ticks while the ship moves. The pose is blended from the pose at the
 * moment an update arrives to the new transform, over the time between updates, so moving ships stay smooth.
 */
final class DistantShipRenderObject implements BatchedShipDrawable {

    final long id;
    final String dimension;
    private int revision;

    private final DistantShipSnapshots.Decoded snapshot = new DistantShipSnapshots.Decoded(
        new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>());
    /** Shipyard block bounds: min x, y, z then max x, y, z, inclusive. */
    private final int[] shipAABB = new int[6];

    // Pose blending. Values use the DistantShipTransforms layout.
    private final double[] from = new double[DistantShipTransforms.SIZE];
    private final double[] to = new double[DistantShipTransforms.SIZE];
    private final Vector3d blendScratchVec = new Vector3d();
    private final Quaterniond blendScratchQuat = new Quaterniond();
    private final Quaterniond blendScratchQuatTo = new Quaterniond();
    private long blendStartNanos;
    private long blendNanos;
    private long poseFrame = Long.MIN_VALUE;

    private final Vector3d position = new Vector3d();
    private final Quaterniond rotation = new Quaterniond();
    private final Quaterniond rotationTo = new Quaterniond();
    private final Vector3d scaling = new Vector3d(1.0);
    private final Vector3d positionInModel = new Vector3d();
    private final Matrix4d shipToWorld = new Matrix4d();
    private final AABBd worldAABB = new AABBd();

    // Mesh, built incrementally on the render thread and swapped in once complete.
    private ShipMesh mesh;
    private boolean hasSnapshot = false;
    private boolean meshEmpty = true;
    private boolean meshDirty = false;
    private ShipMesh pendingMesh;
    private final LongArrayList pendingSections = new LongArrayList();
    private int pendingSectionIndex = 0;
    private Holder<Biome> pendingBiome;
    private final LongLinkedOpenHashSet partialSections = new LongLinkedOpenHashSet();
    private final LongArrayList partialBatch = new LongArrayList();
    private int partsRemaining;

    @FunctionalInterface
    interface SectionStepCompiler {
        int compile(ClientLevel level, DistantShipRenderObject ship, LongList sections, int startIndex,
            ShipMesh targetMesh, int maxSections, long deadlineNanos, boolean allowFirstOverBudget);
    }

    /** The ship's loaded counterpart is drawing, so this copy is not. */
    boolean suppressed;
    /** The server asked to remove this copy. It stays until the loaded ship draws, or a short while. */
    long removeRequestedNanos = -1;

    DistantShipRenderObject(final long id, final String dimension) {
        this.id = id;
        this.dimension = dimension;
    }

    int revision() {
        return revision;
    }

    boolean hasSnapshot() {
        return hasSnapshot;
    }

    void setShipAABB(final int[] shipAABB) {
        System.arraycopy(shipAABB, 0, this.shipAABB, 0, Math.min(6, shipAABB.length));
    }

    void setSnapshot(final int revision, final int[] shipAABB, final DistantShipSnapshots.Decoded decoded) {
        setSnapshot(revision, shipAABB, decoded, 0);
    }

    void setSnapshot(final int revision, final int[] shipAABB, final DistantShipSnapshots.Decoded decoded,
        final int remainingParts) {
        this.revision = revision;
        setShipAABB(shipAABB);
        snapshot.blocks.clear();
        snapshot.blocks.putAll(decoded.blocks);
        snapshot.blockLight.clear();
        snapshot.blockLight.putAll(decoded.blockLight);
        snapshot.skyLight.clear();
        snapshot.skyLight.putAll(decoded.skyLight);
        cancelPendingBuild();
        partialSections.clear();
        this.partsRemaining = remainingParts;
        if (remainingParts == 0) {
            snapshotComplete();
        }
    }

    boolean isReceivingSnapshot() {
        return partsRemaining > 0;
    }

    void addSnapshotPart(final DistantShipSnapshots.Decoded part) {
        for (final LongIterator it = part.sections.iterator(); it.hasNext(); ) {
            final long key = it.nextLong();
            replace(snapshot.blocks, part.blocks, key);
            replace(snapshot.blockLight, part.blockLight, key);
            replace(snapshot.skyLight, part.skyLight, key);
        }
        if (--partsRemaining == 0) {
            snapshotComplete();
        }
    }

    private void snapshotComplete() {
        this.hasSnapshot = true;
        this.meshDirty = true;
    }

    void applySections(final int revision, final int[] shipAABB, final DistantShipSnapshots.Decoded changed,
        final long[] removed) {
        this.revision = revision;
        setShipAABB(shipAABB);
        final LongLinkedOpenHashSet touched = new LongLinkedOpenHashSet(changed.sections);
        for (final long key : removed) {
            touched.add(key);
        }
        for (final LongIterator it = touched.iterator(); it.hasNext(); ) {
            final long key = it.nextLong();
            replace(snapshot.blocks, changed.blocks, key);
            replace(snapshot.blockLight, changed.blockLight, key);
            replace(snapshot.skyLight, changed.skyLight, key);
        }
        if (mesh == null || meshDirty) {
            cancelPendingBuild();
            partialSections.clear();
            meshDirty = true;
            return;
        }
        for (final LongIterator it = touched.iterator(); it.hasNext(); ) {
            final long key = it.nextLong();
            partialSections.add(key);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        final long neighbour = SectionPos.offset(key, dx, dy, dz);
                        if (snapshot.blocks.containsKey(neighbour) || mesh.hasSection(neighbour)) {
                            partialSections.add(neighbour);
                        }
                    }
                }
            }
        }
    }

    private static <T> void replace(final Long2ObjectMap<T> target, final Long2ObjectMap<T> source, final long key) {
        final T value = source.get(key);
        if (value != null) {
            target.put(key, value);
        } else {
            target.remove(key);
        }
    }

    /** Jump to a transform without blending. */
    void setTransform(final double[] transform, final int offset) {
        System.arraycopy(transform, offset, to, 0, DistantShipTransforms.SIZE);
        System.arraycopy(transform, offset, from, 0, DistantShipTransforms.SIZE);
        blendNanos = 0;
        poseFrame = Long.MIN_VALUE;
    }

    /** Blend from the current pose to a new transform over {@code durationNanos}: the time until the next update. */
    void blendTo(final double[] transform, final int offset, final long durationNanos) {
        blendTo(transform, offset, durationNanos, System.nanoTime());
    }

    void blendTo(final double[] transform, final int offset, final long durationNanos, final long nowNanos) {
        writePose(nowNanos, from);
        System.arraycopy(transform, offset, to, 0, DistantShipTransforms.SIZE);
        final int p = DistantShipTransforms.POSITION;
        final int r = DistantShipTransforms.ROTATION;
        final int s = DistantShipTransforms.SCALING;
        final int m = DistantShipTransforms.POSITION_IN_MODEL;
        final double dmx = to[m] - from[m];
        final double dmy = to[m + 1] - from[m + 1];
        final double dmz = to[m + 2] - from[m + 2];
        if (dmx != 0.0 || dmy != 0.0 || dmz != 0.0) {
            blendScratchVec.set(dmx * from[s], dmy * from[s + 1], dmz * from[s + 2]);
            blendScratchQuat.set(from[r], from[r + 1], from[r + 2], from[r + 3]).normalize().transform(blendScratchVec);
            from[p] += blendScratchVec.x;
            from[p + 1] += blendScratchVec.y;
            from[p + 2] += blendScratchVec.z;
            from[m] = to[m];
            from[m + 1] = to[m + 1];
            from[m + 2] = to[m + 2];
        }
        blendNanos = durationNanos;
        blendStartNanos = nowNanos;
        poseFrame = Long.MIN_VALUE;
    }

    /** Write the blended pose at {@code nanos} into {@code out}, in the transform layout. */
    private void writePose(final long nanos, final double[] out) {
        final double t = blendFactor(nanos);
        for (int i = 0; i < DistantShipTransforms.SIZE; i++) {
            out[i] = from[i] + (to[i] - from[i]) * t;
        }
        final int r = DistantShipTransforms.ROTATION;
        blendScratchQuat.set(from[r], from[r + 1], from[r + 2], from[r + 3]);
        blendScratchQuatTo.set(to[r], to[r + 1], to[r + 2], to[r + 3]);
        blendScratchQuat.slerp(blendScratchQuatTo, t).normalize();
        out[r] = blendScratchQuat.x;
        out[r + 1] = blendScratchQuat.y;
        out[r + 2] = blendScratchQuat.z;
        out[r + 3] = blendScratchQuat.w;
    }

    private double blendFactor(final long nanos) {
        if (blendNanos <= 0) return 1.0;
        return Math.max(0.0, Math.min(1.0, (double) (nanos - blendStartNanos) / blendNanos));
    }

    /** Compute the pose for this frame, once per frame. */
    void updatePose(final long frame) {
        updatePose(frame, System.nanoTime());
    }

    void updatePose(final long frame, final long nowNanos) {
        if (poseFrame == frame) return;
        poseFrame = frame;
        final double t = blendFactor(nowNanos);
        final int p = DistantShipTransforms.POSITION;
        final int s = DistantShipTransforms.SCALING;
        final int m = DistantShipTransforms.POSITION_IN_MODEL;
        final int r = DistantShipTransforms.ROTATION;
        position.set(lerp(p, t), lerp(p + 1, t), lerp(p + 2, t));
        scaling.set(lerp(s, t), lerp(s + 1, t), lerp(s + 2, t));
        positionInModel.set(lerp(m, t), lerp(m + 1, t), lerp(m + 2, t));
        rotation.set(from[r], from[r + 1], from[r + 2], from[r + 3]);
        rotationTo.set(to[r], to[r + 1], to[r + 2], to[r + 3]);
        rotation.slerp(rotationTo, t).normalize();

        // Same composition as a ship transform: translate, rotate, scale, then move the shipyard origin.
        shipToWorld.translation(position).rotate(rotation).scale(scaling)
            .translate(-positionInModel.x, -positionInModel.y, -positionInModel.z);
        worldAABB.setMin(shipAABB[0], shipAABB[1], shipAABB[2])
            .setMax(shipAABB[3] + 1.0, shipAABB[4] + 1.0, shipAABB[5] + 1.0)
            .transform(shipToWorld);
    }

    private double lerp(final int index, final double t) {
        return from[index] + (to[index] - from[index]) * t;
    }

    /** Build the mesh, or rebuild some of its sections, because the blocks changed. */
    boolean needsMesh() {
        return partsRemaining == 0 && (meshDirty || !partialSections.isEmpty());
    }

    boolean isBuildInProgress() {
        return pendingMesh != null;
    }

    static SectionStepCompiler compilerFor(final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final DistantShipBlockView view,
        final AnimatedSpriteIndex spriteIndex) {
        return (lvl, ship, sections, startIndex, targetMesh, maxSec, deadline, allowFirst) -> {
            if (ship.pendingBiome == null) {
                // Tint with the biome below the ship. Unloaded chunks report the default biome.
                ship.pendingBiome = lvl.getBiome(BlockPos.containing(
                    (ship.worldAABB.minX() + ship.worldAABB.maxX()) * 0.5,
                    (ship.worldAABB.minY() + ship.worldAABB.maxY()) * 0.5,
                    (ship.worldAABB.minZ() + ship.worldAABB.maxZ()) * 0.5));
            }
            view.set(lvl, ship.snapshot, ship.pendingBiome);
            try {
                return compiler.compileSectionsBudgeted(lvl, dispatcher, view, ship.snapshot.blocks::get,
                    sections, startIndex, targetMesh, spriteIndex, maxSec, deadline, allowFirst);
            } finally {
                view.clear();
            }
        };
    }

    int buildMeshStep(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final DistantShipBlockView view,
        final AnimatedSpriteIndex spriteIndex, final int maxSections, final long deadlineNanos,
        final boolean allowFirstOverBudget) {
        return buildMeshStep(level, maxSections, deadlineNanos, allowFirstOverBudget,
            compilerFor(dispatcher, compiler, view, spriteIndex));
    }

    int buildMeshStep(final ClientLevel level, final int maxSections, final long deadlineNanos,
        final boolean allowFirstOverBudget, final SectionStepCompiler stepCompiler) {
        if (partsRemaining > 0) {
            return 0;
        }
        if (!meshDirty) {
            return partialSections.isEmpty() ? 0
                : rebuildSectionsStep(level, maxSections, deadlineNanos, allowFirstOverBudget, stepCompiler);
        }
        if (pendingMesh == null) {
            pendingSections.clear();
            pendingSections.addAll(snapshot.blocks.keySet());
            pendingSectionIndex = 0;
            pendingBiome = null;
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            for (int i = 0; i < pendingSections.size(); i++) {
                final long pos = pendingSections.getLong(i);
                minX = Math.min(minX, SectionPos.x(pos));
                minZ = Math.min(minZ, SectionPos.z(pos));
            }
            if (minX == Integer.MAX_VALUE || pendingSections.isEmpty()) {
                pendingSections.clear();
                swapMesh(null);
                meshDirty = false;
                return 0;
            }
            pendingMesh = new ShipMesh(minX << 4, level.getMinBuildHeight(), minZ << 4);
        }
        final int compiled = stepCompiler.compile(level, this, pendingSections, pendingSectionIndex,
            pendingMesh, maxSections, deadlineNanos, allowFirstOverBudget);
        pendingSectionIndex += compiled;
        if (pendingSectionIndex >= pendingSections.size()) {
            final ShipMesh completed = pendingMesh;
            pendingMesh = null;
            pendingSections.clear();
            pendingSectionIndex = 0;
            swapMesh(completed);
            meshDirty = false;
        }
        return compiled;
    }

    private int rebuildSectionsStep(final ClientLevel level, final int maxSections, final long deadlineNanos,
        final boolean allowFirstOverBudget, final SectionStepCompiler stepCompiler) {
        partialBatch.clear();
        for (final LongIterator it = partialSections.iterator(); it.hasNext() && partialBatch.size() < maxSections; ) {
            partialBatch.add(it.nextLong());
        }
        final int compiled = stepCompiler.compile(level, this, partialBatch, 0, mesh, maxSections, deadlineNanos,
            allowFirstOverBudget);
        for (int i = 0; i < compiled; i++) {
            partialSections.remove(partialBatch.getLong(i));
        }
        partialBatch.clear();
        if (mesh.isEmpty()) {
            mesh.close();
            mesh = null;
            meshEmpty = true;
            partialSections.clear();
        }
        return compiled;
    }

    private void cancelPendingBuild() {
        if (pendingMesh != null) {
            pendingMesh.close();
            pendingMesh = null;
        }
        pendingSections.clear();
        pendingSectionIndex = 0;
        pendingBiome = null;
    }

    private void swapMesh(final ShipMesh next) {
        if (mesh != null) {
            mesh.close();
            mesh = null;
        }
        if (next != null && next.isEmpty()) {
            next.close();
            mesh = null;
            meshEmpty = true;
        } else {
            mesh = next;
            meshEmpty = mesh == null;
        }
    }

    /** Free the GPU mesh but keep the blocks, so it can be built again. */
    void freeMesh() {
        cancelPendingBuild();
        partialSections.clear();
        if (mesh != null) {
            mesh.close();
            mesh = null;
        }
        meshEmpty = true;
        meshDirty = true;
    }

    @Override
    public ShipMesh getMesh() {
        return mesh;
    }

    @Override
    public boolean isEmpty() {
        return meshEmpty;
    }

    @Override
    public Vector3dc renderPosition() {
        return position;
    }

    @Override
    public Quaterniondc renderRotation() {
        return rotation;
    }

    @Override
    public Vector3dc renderScaling() {
        return scaling;
    }

    @Override
    public Vector3dc renderPositionInModel() {
        return positionInModel;
    }

    @Override
    public Matrix4dc renderShipToWorld() {
        return shipToWorld;
    }

    @Override
    public AABBdc renderWorldAABB() {
        return worldAABB;
    }

    @Override
    public void close() {
        freeMesh();
        snapshot.blocks.clear();
        snapshot.blockLight.clear();
        snapshot.skyLight.clear();
    }
}
