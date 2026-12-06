package org.valkyrienskies.mod.common.render.batched;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferUploader;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryUtil;

final class ShipLayerArena implements AutoCloseable {

    static final int MAX_SHORT_QUADS = 16383; // 16383 * 4 + 3 = 65535 (max unsigned short)
    static final int INDICES_PER_QUAD = 6;
    static final int BYTES_PER_QUAD = QuadBucketer.BYTES_PER_QUAD;

    static boolean bypassGlStateManager = false;

    private static int sharedIndexBuffer = 0;

    static final class Slice {
        int firstQuad;
        int capacityQuads;
        int quadCount;
        int denseIndex;
        final int[] bucketCounts = new int[QuadBucketer.BUCKET_COUNT];
        float negXMax, posXMin;
        float negYMax, posYMin;
        float negZMax, posZMin;

        void copyMetadataFrom(final QuadBucketer.Result result) {
            this.quadCount = result.quadCount;
            System.arraycopy(result.bucketCounts, 0, this.bucketCounts, 0, QuadBucketer.BUCKET_COUNT);
            this.negXMax = result.negXMax;
            this.posXMin = result.posXMin;
            this.negYMax = result.negYMax;
            this.posYMin = result.posYMin;
            this.negZMax = result.negZMax;
            this.posZMin = result.posZMin;
        }
    }

    private int vao = 0;
    private int vbo = 0;
    private final QuadArenaAllocator allocator = new QuadArenaAllocator(0);
    private final ArrayList<Slice> activeSlices = new ArrayList<>();
    private int liveQuads = 0;

    static void deleteSharedIndexBuffer() {
        if (sharedIndexBuffer != 0) {
            GL15.glDeleteBuffers(sharedIndexBuffer);
            sharedIndexBuffer = 0;
        }
    }

    private static int ensureSharedIndexBuffer() {
        if (sharedIndexBuffer != 0 && GL15.glIsBuffer(sharedIndexBuffer)) {
            return sharedIndexBuffer;
        }
        sharedIndexBuffer = 0;
        final int indexCount = MAX_SHORT_QUADS * INDICES_PER_QUAD;
        final long byteSize = (long) indexCount * Short.BYTES;
        final long ptr = MemoryUtil.nmemAlloc(byteSize);
        try {
            long cursor = ptr;
            for (int q = 0; q < MAX_SHORT_QUADS; q++) {
                final short base = (short) (q * 4);
                MemoryUtil.memPutShort(cursor, base);
                MemoryUtil.memPutShort(cursor + 2, (short) (base + 1));
                MemoryUtil.memPutShort(cursor + 4, (short) (base + 2));
                MemoryUtil.memPutShort(cursor + 6, (short) (base + 2));
                MemoryUtil.memPutShort(cursor + 8, (short) (base + 3));
                MemoryUtil.memPutShort(cursor + 10, base);
                cursor += 12;
            }
            sharedIndexBuffer = GL15.glGenBuffers();
            bindVaoRaw(0);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIndexBuffer);
            GL15.nglBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, byteSize, ptr, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        } finally {
            MemoryUtil.nmemFree(ptr);
        }
        return sharedIndexBuffer;
    }

    int vboId() {
        return vbo;
    }

    int vaoId() {
        return vao;
    }

    int liveQuads() {
        return liveQuads;
    }

    int capacityQuads() {
        return allocator.capacityQuads();
    }

    boolean isEmpty() {
        return activeSlices.isEmpty();
    }

    Slice uploadSection(final Slice existing, final ByteBuffer quadBytes, final QuadBucketer.Result meta) {
        final int newQuads = meta.quadCount;
        if (newQuads <= 0 || quadBytes == null) {
            if (existing != null) {
                freeSlice(existing);
            }
            return null;
        }

        if (existing != null && QuadArenaAllocator.canReuseInPlace(existing.capacityQuads, newQuads)) {
            liveQuads += newQuads - existing.quadCount;
            existing.copyMetadataFrom(meta);
            uploadSliceData(existing.firstQuad, newQuads, quadBytes);
            return existing;
        }

        if (existing != null) {
            freeSlice(existing);
        }

        final int allocQuads = QuadArenaAllocator.roundedCapacity(newQuads);
        int startQuad = allocator.allocate(allocQuads);
        if (startQuad < 0) {
            growOrCompact(allocQuads);
            startQuad = allocator.allocate(allocQuads);
            if (startQuad < 0) {
                throw new IllegalStateException("Arena allocation failed after compaction for " + allocQuads + " quads");
            }
        }

        final Slice slice = new Slice();
        slice.firstQuad = startQuad;
        slice.capacityQuads = allocQuads;
        slice.copyMetadataFrom(meta);
        slice.denseIndex = activeSlices.size();
        activeSlices.add(slice);
        liveQuads += newQuads;
        uploadSliceData(startQuad, newQuads, quadBytes);
        return slice;
    }

    void freeSlice(final Slice slice) {
        if (slice == null) {
            return;
        }
        allocator.free(slice.firstQuad, slice.capacityQuads);
        liveQuads -= slice.quadCount;
        final int idx = slice.denseIndex;
        final int lastIdx = activeSlices.size() - 1;
        if (idx >= 0 && idx <= lastIdx) {
            if (idx != lastIdx) {
                final Slice moved = activeSlices.get(lastIdx);
                activeSlices.set(idx, moved);
                moved.denseIndex = idx;
            }
            activeSlices.remove(lastIdx);
        }
        slice.denseIndex = -1;
    }

    void drawMulti(final IntBuffer counts, final PointerBuffer indexOffsets, final IntBuffer baseVertices,
        final int drawCount) {
        if (drawCount <= 0 || vao == 0) {
            return;
        }
        bindVao(vao);
        if (drawCount == 1) {
            GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, counts.get(0), GL11.GL_UNSIGNED_SHORT, 0L,
                baseVertices.get(0));
        } else {
            counts.position(0).limit(drawCount);
            indexOffsets.position(0).limit(drawCount);
            baseVertices.position(0).limit(drawCount);
            try {
                GL32.glMultiDrawElementsBaseVertex(GL11.GL_TRIANGLES, counts, GL11.GL_UNSIGNED_SHORT, indexOffsets,
                    baseVertices);
            } finally {
                counts.clear();
                indexOffsets.clear();
                baseVertices.clear();
            }
        }
    }

    private void uploadSliceData(final int startQuad, final int quadCount, final ByteBuffer quadBytes) {
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.nglBufferSubData(GL15.GL_ARRAY_BUFFER, (long) startQuad * BYTES_PER_QUAD,
            (long) quadCount * BYTES_PER_QUAD, MemoryUtil.memAddress(quadBytes));
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private void growOrCompact(final int neededNewQuads) {
        int packedTotal = 0;
        for (int i = 0; i < activeSlices.size(); i++) {
            packedTotal += compactCapacity(activeSlices.get(i).quadCount);
        }
        final int minRequired = packedTotal + neededNewQuads;
        final int targetWithSlack = minRequired + (minRequired >> 2);
        final int curCap = allocator.capacityQuads();

        int newCap;
        if (curCap > 0 && packedTotal <= (curCap >> 1) && minRequired <= curCap) {
            newCap = curCap;
        } else {
            newCap = Math.max(Math.max(256, curCap * 2), (targetWithSlack + 15) & ~15);
        }
        if (newCap < minRequired) {
            newCap = (minRequired + 15) & ~15;
        }

        final long newByteSize = (long) newCap * BYTES_PER_QUAD;
        final int newVbo = GL15.glGenBuffers();
        int writeQuad = 0;

        if (vbo == 0 || activeSlices.isEmpty()) {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, newVbo);
            GL15.nglBufferData(GL15.GL_ARRAY_BUFFER, newByteSize, MemoryUtil.NULL, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        } else {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, newVbo);
            GL15.nglBufferData(GL31.GL_COPY_WRITE_BUFFER, newByteSize, MemoryUtil.NULL, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, vbo);
            for (int i = 0; i < activeSlices.size(); i++) {
                final Slice slice = activeSlices.get(i);
                final long copyBytes = (long) slice.quadCount * BYTES_PER_QUAD;
                GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER,
                    (long) slice.firstQuad * BYTES_PER_QUAD, (long) writeQuad * BYTES_PER_QUAD, copyBytes);
                final int packedCap = compactCapacity(slice.quadCount);
                slice.firstQuad = writeQuad;
                slice.capacityQuads = packedCap;
                writeQuad += packedCap;
            }
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
        }

        if (vbo != 0) {
            GL15.glDeleteBuffers(vbo);
        }
        vbo = newVbo;
        configureVao(vbo);
        allocator.reset(newCap, writeQuad);
    }

    private void configureVao(final int targetVbo) {
        final int ebo = ensureSharedIndexBuffer();
        if (vao == 0) {
            vao = GL30.glGenVertexArrays();
        }
        bindVao(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, targetVbo);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);

        final int stride = QuadBucketer.VERTEX_BYTES; // 32
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0L); // Position

        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, stride, 12L); // Color

        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, stride, 16L); // UV0

        GL20.glEnableVertexAttribArray(3);
        GL30.glVertexAttribIPointer(3, 2, GL11.GL_SHORT, stride, 24L); // UV2

        GL20.glEnableVertexAttribArray(4);
        GL20.glVertexAttribPointer(4, 3, GL11.GL_BYTE, true, stride, 28L); // Normal

        bindVao(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private static int compactCapacity(final int quadCount) {
        return Math.max(16, (quadCount + 15) & ~15);
    }

    private static void bindVao(final int vaoId) {
        if (bypassGlStateManager) {
            GL30.glBindVertexArray(vaoId);
        } else {
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(vaoId);
        }
    }

    private static void bindVaoRaw(final int vaoId) {
        if (bypassGlStateManager) {
            GL30.glBindVertexArray(vaoId);
        } else {
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(vaoId);
        }
    }

    @Override
    public void close() {
        activeSlices.clear();
        liveQuads = 0;
        allocator.reset(0, 0);
        if (vao != 0) {
            if (!bypassGlStateManager) {
                BufferUploader.invalidate();
                GlStateManager._glBindVertexArray(0);
            } else {
                GL30.glBindVertexArray(0);
            }
            GL30.glDeleteVertexArrays(vao);
            vao = 0;
        }
        if (vbo != 0) {
            GL15.glDeleteBuffers(vbo);
            vbo = 0;
        }
    }
}
