package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ColorResolver;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.ClientShip;

/** Rebuild only tinted sections whose sampled biome colors changed. */
final class ShipBiomeTintCache {
    private record Sample(BlockPos position, ColorResolver resolver) { }

    private final Long2ObjectOpenHashMap<HashMap<Sample, Integer>> bySection = new Long2ObjectOpenHashMap<>();
    private final Vector3d world = new Vector3d();

    void clear() {
        bySection.clear();
    }

    void clearSection(final long secPos) {
        bySection.remove(secPos);
    }

    int sample(final ClientLevel level, final ClientShip ship, final BlockPos position,
        final ColorResolver resolver) {
        final long secPos = SectionPos.asLong(
            position.getX() >> 4, position.getY() >> 4, position.getZ() >> 4);
        HashMap<Sample, Integer> map = bySection.get(secPos);
        if (map == null) {
            map = new HashMap<>(4);
            bySection.put(secPos, map);
        }
        final Sample key = new Sample(position.immutable(), resolver);
        final Integer cached = map.get(key);
        if (cached != null) {
            return cached;
        }
        final int value = color(level, ship, key);
        map.put(key, value);
        return value;
    }

    boolean collectChangedSections(final ClientLevel level, final ClientShip ship,
        final LongOpenHashSet outDirtySections) {
        if (bySection.isEmpty()) {
            return false;
        }
        boolean any = false;
        final var it = bySection.long2ObjectEntrySet().iterator();
        while (it.hasNext()) {
            final var secEntry = it.next();
            final HashMap<Sample, Integer> map = secEntry.getValue();
            for (final var entry : map.entrySet()) {
                if (color(level, ship, entry.getKey()) != entry.getValue()) {
                    outDirtySections.add(secEntry.getLongKey());
                    any = true;
                    break;
                }
            }
        }
        return any;
    }

    private int color(final ClientLevel level, final ClientShip ship, final Sample sample) {
        final BlockPos position = sample.position();
        ship.getRenderTransform().getShipToWorld().transformPosition(
            world.set(position.getX() + 0.5, position.getY() + 0.5, position.getZ() + 0.5));
        return level.getBlockTint(BlockPos.containing(world.x, world.y, world.z), sample.resolver());
    }
}
