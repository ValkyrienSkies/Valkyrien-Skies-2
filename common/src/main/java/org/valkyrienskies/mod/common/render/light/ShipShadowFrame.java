package org.valkyrienskies.mod.common.render.light;

import java.util.ArrayList;
import java.util.List;
import org.joml.Intersectiond;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;

/** Keep an exact snapshot of the inputs to the shadow buffer. */
final class ShipShadowFrame {
    static final class Entry {
        long shipId;
        List<AABBd> boxes;
        final Matrix4d transform = new Matrix4d();
        final Matrix4d inverse = new Matrix4d();
        final AABBd worldBounds = new AABBd();
    }

    private final ArrayList<Entry> entries = new ArrayList<>();
    private final Vector3d local = new Vector3d();
    private int size;
    private boolean changed;
    private boolean geometryChanged;

    void begin() {
        size = 0;
        changed = false;
        geometryChanged = false;
    }

    AABBd add(final long shipId, final List<AABBd> boxes, final AABBd bounds, final Matrix4dc transform) {
        final Entry entry;
        if (size == entries.size()) {
            entry = new Entry();
            entries.add(entry);
            changed = true;
            geometryChanged = true;
        } else {
            entry = entries.get(size);
        }
        final boolean newGeometry = entry.shipId != shipId || entry.boxes != boxes;
        geometryChanged |= newGeometry;
        if (newGeometry || !entry.transform.equals(transform, 0.0)) {
            entry.shipId = shipId;
            entry.boxes = boxes;
            entry.transform.set(transform);
            transform.invertAffine(entry.inverse);
            bounds.transform(transform, entry.worldBounds);
            changed = true;
        }
        size++;
        return entry.worldBounds;
    }

    void updateCasterHeights(final ShipShadowMapLayout layout) {
        for (int i = 0; i < layout.cascades.length; i += 4) {
            final double x = layout.originX + layout.cascades[i];
            final double z = layout.originZ + layout.cascades[i + 1];
            final double radius = layout.cascades[i + 2];
            double highest = layout.top - layout.range;
            for (int index = 0; index < size; index++) {
                final AABBd bounds = entries.get(index).worldBounds;
                if (bounds.minX > x + radius || bounds.maxX < x - radius
                    || bounds.minZ > z + radius || bounds.maxZ < z - radius) continue;
                highest = Math.max(highest, bounds.maxY - layout.originY);
            }
            layout.cascades[i + 3] = (float) highest;
        }
    }

    boolean covers(final double x, final double y, final double z) {
        for (int i = 0; i < size; i++) {
            final Entry entry = entries.get(i);
            final AABBd bounds = entry.worldBounds;
            if (x < bounds.minX || x > bounds.maxX || z < bounds.minZ || z > bounds.maxZ || y >= bounds.maxY) continue;
            final Matrix4d inverse = entry.inverse;
            inverse.transformPosition(local.set(x, y, z));
            for (int j = 0; j < entry.boxes.size(); j++) {
                final AABBd box = entry.boxes.get(j);
                if (Intersectiond.testRayAab(local.x, local.y, local.z, inverse.m10(), inverse.m11(), inverse.m12(),
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) return true;
            }
        }
        return false;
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
