package org.valkyrienskies.mod.common.render.light;

import java.util.ArrayList;
import java.util.List;
import org.joml.Intersectiond;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.Vector4dc;
import org.joml.primitives.AABBd;

/** Keep an exact snapshot of the inputs to the shadow buffer. */
final class ShipShadowFrame {
    static final class Entry {
        long shipId;
        List<AABBd> boxes;
        final Matrix4d transform = new Matrix4d();
        final Matrix4d inverse = new Matrix4d();
        final AABBd worldBounds = new AABBd();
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

    /** Returns the world box of the boxes, before any cut. */
    AABBd add(final long shipId, final List<AABBd> boxes, final AABBd bounds, final Matrix4dc transform,
        final List<? extends Vector4dc> cuts) {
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
            transform.invertAffine(entry.inverse);
            bounds.transform(transform, entry.worldBounds);
            entry.cuts = cuts;
            changed = true;
        }
        size++;
        return entry.worldBounds;
    }

    /** Whether any of the ships is above a point of the world. */
    boolean covers(final double x, final double y, final double z) {
        for (int i = 0; i < size; i++) {
            final Entry entry = entries.get(i);
            final AABBd bounds = entry.worldBounds;
            if (x < bounds.minX || x > bounds.maxX || z < bounds.minZ || z > bounds.maxZ || y >= bounds.maxY) continue;
            if (covers(entry.boxes, entry.inverse, entry.cuts, x, y, z)) return true;
        }
        return false;
    }

    /** Whether any of a ship's boxes is above a point of the world, in what the cuts leave of it. */
    static boolean covers(final List<AABBd> boxes, final Matrix4dc inverse, final List<? extends Vector4dc> cuts,
        final double x, final double y, final double z) {
        // The part of the ray straight up that the cuts keep, in blocks.
        double from = 0.0, to = Double.POSITIVE_INFINITY;
        for (int i = 0; i < cuts.size(); i++) {
            final Vector4dc cut = cuts.get(i);
            final double here = cut.x() * x + cut.y() * y + cut.z() * z + cut.w();
            if (cut.y() > 0.0) from = Math.max(from, -here / cut.y());
            else if (cut.y() < 0.0) to = Math.min(to, -here / cut.y());
            else if (here < 0.0) return false;
        }
        if (from > to) return false;
        final Vector3d local = inverse.transformPosition(x, y, z, new Vector3d());
        final Vector2d hit = new Vector2d();
        for (int i = 0; i < boxes.size(); i++) {
            final AABBd box = boxes.get(i);
            // The direction is not normalized, so that distances stay in world blocks on a scaled ship.
            if (Intersectiond.intersectRayAab(local.x, local.y, local.z, inverse.m10(), inverse.m11(), inverse.m12(),
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, hit)
                && Math.max(from, hit.x) <= Math.min(to, hit.y)) return true;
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
