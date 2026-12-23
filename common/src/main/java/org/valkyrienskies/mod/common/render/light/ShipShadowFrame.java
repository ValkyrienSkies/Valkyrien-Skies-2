package org.valkyrienskies.mod.common.render.light;

import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector4dc;
import org.joml.primitives.AABBd;

/** Keep an exact snapshot of the inputs to the shadow buffer. */
final class ShipShadowFrame {
    static final class Entry {
        long shipId;
        List<AABBd> boxes;
        final Matrix4d transform = new Matrix4d();
        /** World-space cuts of a split ship's piece; see ShipImage. */
        List<? extends Vector4dc> cuts = List.of();
    }

    private final ArrayList<Entry> entries = new ArrayList<>();
    private int size;
    private boolean changed;
    private boolean geometryChanged;

    void begin() {
        size = 0;
        changed = false;
        geometryChanged = false;
    }

    void add(final long shipId, final List<AABBd> boxes, final Matrix4dc transform,
        final List<? extends Vector4dc> cuts) {
        if (boxes.isEmpty()) return;
        final Entry entry;
        if (size == entries.size()) {
            entry = new Entry();
            entries.add(entry);
            changed = true;
            geometryChanged = true;
        } else {
            entry = entries.get(size);
        }
        final boolean newGeometry = entry.shipId != shipId || entry.boxes != boxes
            // The boxes say where their ship's matrix and cuts are, which moves with the number of cuts before them.
            || entry.cuts.size() != cuts.size();
        geometryChanged |= newGeometry;
        if (newGeometry || !entry.transform.equals(transform, 0.0) || !entry.cuts.equals(cuts)) {
            entry.shipId = shipId;
            entry.boxes = boxes;
            entry.transform.set(transform);
            entry.cuts = cuts;
            changed = true;
        }
        size++;
    }

    boolean finish() {
        if (size != entries.size()) {
            entries.subList(size, entries.size()).clear();
            changed = true;
            geometryChanged = true;
        }
        return changed;
    }

    List<Entry> entries() {
        return entries;
    }

    boolean geometryChanged() {
        return geometryChanged;
    }

    void clear() {
        entries.clear();
        size = 0;
        changed = false;
        geometryChanged = false;
    }
}
