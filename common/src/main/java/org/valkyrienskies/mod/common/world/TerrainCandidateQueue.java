package org.valkyrienskies.mod.common.world;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

/** Chunk positions whose ticket or full status changed since the last drain. */
public final class TerrainCandidateQueue {
    private final int capacity;
    private LongLinkedOpenHashSet positions = new LongLinkedOpenHashSet();
    private boolean overflowed;

    public TerrainCandidateQueue(final int capacity) {
        this.capacity = capacity;
    }

    public synchronized void offer(final long chunkPos) {
        if (overflowed) return;
        if (positions.size() >= capacity && !positions.contains(chunkPos)) {
            positions = new LongLinkedOpenHashSet();
            overflowed = true;
            return;
        }
        positions.add(chunkPos);
    }

    /**
     * Moves all queued positions into {@code target}.
     *
     * @return true if positions were dropped since the last drain, in which case the caller must rescan
     */
    public synchronized boolean drainTo(final LongSet target) {
        target.addAll(positions);
        positions.clear();
        final boolean dropped = overflowed;
        overflowed = false;
        return dropped;
    }
}
