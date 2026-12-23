package org.valkyrienskies.mod.common.render.light;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * Keep box data in ship coordinates. Update only the matrices when ships move. A ship's texels in the transform buffer are
 * its matrix's three rows, then the cuts of a split ship's piece; each of its boxes has the first one's index and the
 * number of cuts.
 */
final class ShipShadowInstances {
    static final int BOX_BYTES = 32;
    /** The clip distances every GL has. A piece has one cut per portal it is in. */
    static final int MAX_CUTS = 8;
    private static boolean warnedOfCuts;
    private ByteBuffer boxes = allocate(BOX_BYTES);
    private ByteBuffer transforms = allocate(48);
    private int count;
    private int maxCuts;

    ByteBuffer boxes() {
        return boxes;
    }

    ByteBuffer transforms() {
        return transforms;
    }

    int count() {
        return count;
    }

    /** The most cuts any of the ships has. */
    int maxCuts() {
        return maxCuts;
    }

    private static int cuts(final ShipShadowFrame.Entry entry) {
        if (entry.cuts.size() > MAX_CUTS && !warnedOfCuts) {
            warnedOfCuts = true;
            org.slf4j.LoggerFactory.getLogger("VS2").error("A ship is cut by {} portals at once; its shadow only follows "
                + "{} of them", entry.cuts.size(), MAX_CUTS);
        }
        return Math.min(entry.cuts.size(), MAX_CUTS);
    }

    void update(final List<ShipShadowFrame.Entry> entries, final boolean geometryChanged,
        final ShipShadowMapLayout layout) {
        if (geometryChanged) {
            count = 0;
            for (final var entry : entries) count = Math.addExact(count, entry.boxes.size());
            boxes = capacity(boxes, Math.multiplyExact(count, BOX_BYTES));
            boxes.clear();
        }
        maxCuts = 0;
        int texels = 0;
        for (final var entry : entries) {
            maxCuts = Math.max(maxCuts, cuts(entry));
            texels += 3 + cuts(entry);
        }
        transforms = capacity(transforms, Math.multiplyExact(texels, 16));
        transforms.clear();
        for (int index = 0; index < entries.size(); index++) {
            final var entry = entries.get(index);
            final int first = transforms.position() / 16, cuts = cuts(entry);
            // An anchor keeps large shipyard coordinates out of the float box data.
            final var anchor = entry.boxes.get(0);
            final double x = anchor.minX, y = anchor.minY, z = anchor.minZ;
            if (geometryChanged) for (final var box : entry.boxes) {
                boxes.putFloat((float) ((box.minX + box.maxX) * 0.5 - x))
                    .putFloat((float) ((box.minY + box.maxY) * 0.5 - y))
                    .putFloat((float) ((box.minZ + box.maxZ) * 0.5 - z)).putFloat(first);
                boxes.putFloat((float) ((box.maxX - box.minX) * 0.5))
                    .putFloat((float) ((box.maxY - box.minY) * 0.5))
                    .putFloat((float) ((box.maxZ - box.minZ) * 0.5)).putFloat(cuts);
            }
            final var m = entry.transform;
            transforms.putFloat((float) m.m00()).putFloat((float) m.m10()).putFloat((float) m.m20())
                .putFloat((float) (m.m00() * x + m.m10() * y + m.m20() * z + m.m30() - layout.originX));
            transforms.putFloat((float) m.m01()).putFloat((float) m.m11()).putFloat((float) m.m21())
                .putFloat((float) (m.m01() * x + m.m11() * y + m.m21() * z + m.m31() - layout.originY));
            transforms.putFloat((float) m.m02()).putFloat((float) m.m12()).putFloat((float) m.m22())
                .putFloat((float) (m.m02() * x + m.m12() * y + m.m22() * z + m.m32() - layout.originZ));
            for (int i = 0; i < cuts; i++) {
                final var cut = entry.cuts.get(i);
                transforms.putFloat((float) cut.x()).putFloat((float) cut.y()).putFloat((float) cut.z()).putFloat((float)
                    (cut.w() + cut.x() * layout.originX + cut.y() * layout.originY + cut.z() * layout.originZ));
            }
        }
        if (geometryChanged) boxes.flip();
        transforms.flip();
    }

    void clear() {
        if (count == 0 && boxes.capacity() == BOX_BYTES && transforms.capacity() == 48) return;
        boxes = allocate(BOX_BYTES);
        transforms = allocate(48);
        count = 0;
        maxCuts = 0;
    }

    private static ByteBuffer allocate(final int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    private static ByteBuffer capacity(final ByteBuffer buffer, final int bytes) {
        if (buffer.capacity() >= bytes) return buffer;
        return allocate((int) Math.min(Integer.MAX_VALUE, Math.max(bytes, buffer.capacity() * 2L)));
    }
}
