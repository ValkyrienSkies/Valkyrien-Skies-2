package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

final class ShipMesh implements AutoCloseable {

    static final class SectionRecord {
        final long secPos;
        final int originX;
        final int originY;
        final int originZ;
        int denseIndex;
        float minX, minY, minZ;
        float maxX, maxY, maxZ;
        float centerX, centerY, centerZ;
        int layerMask;
        final ShipLayerArena.Slice[] slices = new ShipLayerArena.Slice[ShipSectionCompiler.LAYER_COUNT];
        ShipSectionMesh sortedMesh;
        TextureAtlasSprite[] animatedSprites;

        SectionRecord(final long secPos, final int originX, final int originY, final int originZ) {
            this.secPos = secPos;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
        }

        void closeSorted() {
            if (sortedMesh != null) {
                sortedMesh.close();
                sortedMesh = null;
            }
        }
    }

    final ShipLayerArena[] arenas = new ShipLayerArena[ShipSectionCompiler.LAYER_COUNT];
    final ArrayList<SectionRecord> sections = new ArrayList<>();
    private final Long2IntOpenHashMap sectionIndexMap = new Long2IntOpenHashMap();

    final int refX;
    final int refY;
    final int refZ;

    float localMinX, localMinY, localMinZ;
    float localMaxX, localMaxY, localMaxZ;
    private boolean boundsDirty = true;

    ShipMesh(final int refX, final int refY, final int refZ) {
        this.refX = refX;
        this.refY = refY;
        this.refZ = refZ;
        this.sectionIndexMap.defaultReturnValue(-1);
    }

    boolean hasSection(final long secPos) {
        return sectionIndexMap.get(secPos) >= 0;
    }

    void putSection(final long secPos, final int originX, final int originY, final int originZ,
        final ShipSectionCompiler.SectionUpload upload) {

        final int existingIdx = sectionIndexMap.get(secPos);
        if (upload.layerMask == 0) {
            if (existingIdx >= 0) {
                removeSection(secPos);
            }
            return;
        }

        final SectionRecord record;
        if (existingIdx >= 0) {
            record = sections.get(existingIdx);
        } else {
            record = new SectionRecord(secPos, originX, originY, originZ);
            record.denseIndex = sections.size();
            sections.add(record);
            sectionIndexMap.put(secPos, record.denseIndex);
        }

        for (int i = 0; i < ShipSectionCompiler.LAYER_COUNT; i++) {
            if (ShipSectionMesh.isSorted(i)) {
                continue;
            }
            if ((upload.layerMask & (1 << i)) != 0) {
                ShipLayerArena arena = arenas[i];
                if (arena == null) {
                    arena = new ShipLayerArena();
                    arenas[i] = arena;
                }
                record.slices[i] = arena.uploadSection(record.slices[i], upload.layerBytes[i], upload.layerMeta[i]);
            } else if (record.slices[i] != null) {
                final ShipLayerArena arena = arenas[i];
                if (arena != null) {
                    arena.freeSlice(record.slices[i]);
                }
                record.slices[i] = null;
            }
        }

        record.closeSorted();
        record.sortedMesh = upload.sortedMesh;
        upload.sortedMesh = null;

        record.layerMask = upload.layerMask;
        record.minX = upload.minX;
        record.minY = upload.minY;
        record.minZ = upload.minZ;
        record.maxX = upload.maxX;
        record.maxY = upload.maxY;
        record.maxZ = upload.maxZ;
        record.centerX = (upload.minX + upload.maxX) * 0.5f;
        record.centerY = (upload.minY + upload.maxY) * 0.5f;
        record.centerZ = (upload.minZ + upload.maxZ) * 0.5f;
        record.animatedSprites = upload.animatedSprites;
        upload.animatedSprites = null;

        boundsDirty = true;
    }

    void removeSection(final long secPos) {
        final int idx = sectionIndexMap.remove(secPos);
        if (idx < 0) {
            return;
        }
        final int lastIdx = sections.size() - 1;
        final SectionRecord removed = sections.get(idx);
        for (int i = 0; i < ShipSectionCompiler.LAYER_COUNT; i++) {
            if (removed.slices[i] != null) {
                final ShipLayerArena arena = arenas[i];
                if (arena != null) {
                    arena.freeSlice(removed.slices[i]);
                }
                removed.slices[i] = null;
            }
        }
        removed.closeSorted();

        if (idx != lastIdx) {
            final SectionRecord moved = sections.get(lastIdx);
            sections.set(idx, moved);
            moved.denseIndex = idx;
            sectionIndexMap.put(moved.secPos, idx);
        }
        sections.remove(lastIdx);
        boundsDirty = true;
    }

    void ensureBounds() {
        if (!boundsDirty) {
            return;
        }
        boundsDirty = false;
        if (sections.isEmpty()) {
            localMinX = localMinY = localMinZ = 0.0f;
            localMaxX = localMaxY = localMaxZ = 0.0f;
            return;
        }
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < sections.size(); i++) {
            final SectionRecord r = sections.get(i);
            if (r.minX < minX) minX = r.minX;
            if (r.minY < minY) minY = r.minY;
            if (r.minZ < minZ) minZ = r.minZ;
            if (r.maxX > maxX) maxX = r.maxX;
            if (r.maxY > maxY) maxY = r.maxY;
            if (r.maxZ > maxZ) maxZ = r.maxZ;
        }
        localMinX = minX;
        localMinY = minY;
        localMinZ = minZ;
        localMaxX = maxX;
        localMaxY = maxY;
        localMaxZ = maxZ;
    }

    boolean isEmpty() {
        return sections.isEmpty();
    }

    @Override
    public void close() {
        for (int i = 0; i < sections.size(); i++) {
            sections.get(i).closeSorted();
        }
        sections.clear();
        sectionIndexMap.clear();
        for (int i = 0; i < arenas.length; i++) {
            if (arenas[i] != null) {
                arenas[i].close();
                arenas[i] = null;
            }
        }
        boundsDirty = true;
    }
}
