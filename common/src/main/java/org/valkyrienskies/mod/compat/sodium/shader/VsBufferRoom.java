package org.valkyrienskies.mod.compat.sodium.shader;

import java.util.Map;
import java.util.TreeMap;

/**
 * Hands out room in a buffer, first fit, so that what a ship has in one stays where it is while others come and go. In
 * whatever unit its user counts in; it knows nothing of the buffer itself.
 */
final class VsBufferRoom {
    /** Start to size of every piece handed out. */
    private final TreeMap<Integer, Integer> taken = new TreeMap<>();

    int allocate(final int size) {
        if (size <= 0) throw new IllegalArgumentException("No room to give for " + size);
        int at = 0;
        for (final Map.Entry<Integer, Integer> piece : taken.entrySet()) {
            if (piece.getKey() - at >= size) break;
            at = piece.getKey() + piece.getValue();
        }
        taken.put(at, size);
        return at;
    }

    void free(final int at) {
        if (taken.remove(at) == null) throw new IllegalStateException("Nothing was at " + at);
    }

    /** What comes after everything handed out. */
    int end() {
        final Map.Entry<Integer, Integer> last = taken.lastEntry();
        return last == null ? 0 : Math.addExact(last.getKey(), last.getValue());
    }

    void clear() {
        taken.clear();
    }
}
