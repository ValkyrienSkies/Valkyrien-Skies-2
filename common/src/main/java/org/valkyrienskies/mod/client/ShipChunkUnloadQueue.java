package org.valkyrienskies.mod.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.ChunkPos;
import org.valkyrienskies.core.api.ships.properties.ChunkClaim;

public final class ShipChunkUnloadQueue {
    private final Long2ObjectOpenHashMap<LongOpenHashSet> cached = new Long2ObjectOpenHashMap<>();
    private final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();

    public void track(final int x, final int z) {
        final long position = ChunkPos.asLong(x, z);
        pending.remove(position);
        final long claim = ChunkClaim.Companion.getClaimThenToLong(x, z);
        cached.computeIfAbsent(claim, key -> new LongOpenHashSet(4)).add(position);
    }

    public void unload(final long claim) {
        final LongOpenHashSet positions = cached.remove(claim);
        if (positions != null) pending.addAll(positions);
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public long removeFirst() {
        return pending.removeFirstLong();
    }
}
