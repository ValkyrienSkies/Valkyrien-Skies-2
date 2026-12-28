package org.valkyrienskies.mod.common.render.batched;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.system.MemoryUtil;

final class QuadBucketer implements AutoCloseable {

    static final int VERTEX_BYTES = DefaultVertexFormat.BLOCK.getVertexSize(); // 32
    static final int QUADS_PER_VERTICES = 4;
    static final int BYTES_PER_QUAD = VERTEX_BYTES * QUADS_PER_VERTICES; // 128

    static final int BUCKET_UNASSIGNED = 0;
    static final int BUCKET_NEG_X = 1;
    static final int BUCKET_POS_X = 2;
    static final int BUCKET_NEG_Y = 3;
    static final int BUCKET_POS_Y = 4;
    static final int BUCKET_NEG_Z = 5;
    static final int BUCKET_POS_Z = 6;
    static final int BUCKET_COUNT = 7;
    static final int ALL_BUCKETS_MASK = (1 << BUCKET_COUNT) - 1;

    private static final float AXIS_TOLERANCE = 0.999f;
    private static final float PLANE_TOLERANCE = 1.0e-4f;
    private static final float VISIBILITY_EPS = 1.0e-3f;

    static final class Result {
        int quadCount;
        final int[] bucketCounts = new int[BUCKET_COUNT];
        float minX, minY, minZ;
        float maxX, maxY, maxZ;
        float negXMax, posXMin;
        float negYMax, posYMin;
        float negZMax, posZMin;
        ByteBuffer output;

        void reset() {
            quadCount = 0;
            Arrays.fill(bucketCounts, 0);
            minX = minY = minZ = Float.POSITIVE_INFINITY;
            maxX = maxY = maxZ = Float.NEGATIVE_INFINITY;
            negXMax = Float.NEGATIVE_INFINITY;
            posXMin = Float.POSITIVE_INFINITY;
            negYMax = Float.NEGATIVE_INFINITY;
            posYMin = Float.POSITIVE_INFINITY;
            negZMax = Float.NEGATIVE_INFINITY;
            posZMin = Float.POSITIVE_INFINITY;
        }
    }

    private long scratchAddr;
    private ByteBuffer scratchBuf;
    private int scratchCapacityBytes;

    private int[] quadBuckets = new int[256];
    private final int[] bucketOffsets = new int[BUCKET_COUNT];

    QuadBucketer() {
        ensureScratch(64 * 1024);
    }

    void bucket(final ByteBuffer vertexBuffer, final AnimatedSpriteIndex spriteIndex,
        final Set<TextureAtlasSprite> animatedOut, final Result out) {
        out.reset();
        final int totalBytes = vertexBuffer.remaining();
        final int quadCount = totalBytes / BYTES_PER_QUAD;
        if (quadCount <= 0) {
            out.output = null;
            return;
        }
        out.quadCount = quadCount;
        if (quadBuckets.length < quadCount) {
            quadBuckets = new int[Math.max(quadCount, quadBuckets.length * 2)];
        }
        ensureScratch(quadCount * BYTES_PER_QUAD);

        final long srcBase = MemoryUtil.memAddress(vertexBuffer);
        for (int q = 0; q < quadCount; q++) {
            final long qAddr = srcBase + (long) q * BYTES_PER_QUAD;
            final float x0 = MemoryUtil.memGetFloat(qAddr);
            final float y0 = MemoryUtil.memGetFloat(qAddr + 4);
            final float z0 = MemoryUtil.memGetFloat(qAddr + 8);

            final float x1 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES);
            final float y1 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES + 4);
            final float z1 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES + 8);

            final float x2 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 2);
            final float y2 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 2 + 4);
            final float z2 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 2 + 8);

            final float x3 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 3);
            final float y3 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 3 + 4);
            final float z3 = MemoryUtil.memGetFloat(qAddr + VERTEX_BYTES * 3 + 8);

            if (x0 < out.minX) out.minX = x0;
            if (x1 < out.minX) out.minX = x1;
            if (x2 < out.minX) out.minX = x2;
            if (x3 < out.minX) out.minX = x3;
            if (x0 > out.maxX) out.maxX = x0;
            if (x1 > out.maxX) out.maxX = x1;
            if (x2 > out.maxX) out.maxX = x2;
            if (x3 > out.maxX) out.maxX = x3;

            if (y0 < out.minY) out.minY = y0;
            if (y1 < out.minY) out.minY = y1;
            if (y2 < out.minY) out.minY = y2;
            if (y3 < out.minY) out.minY = y3;
            if (y0 > out.maxY) out.maxY = y0;
            if (y1 > out.maxY) out.maxY = y1;
            if (y2 > out.maxY) out.maxY = y2;
            if (y3 > out.maxY) out.maxY = y3;

            if (z0 < out.minZ) out.minZ = z0;
            if (z1 < out.minZ) out.minZ = z1;
            if (z2 < out.minZ) out.minZ = z2;
            if (z3 < out.minZ) out.minZ = z3;
            if (z0 > out.maxZ) out.maxZ = z0;
            if (z1 > out.maxZ) out.maxZ = z1;
            if (z2 > out.maxZ) out.maxZ = z2;
            if (z3 > out.maxZ) out.maxZ = z3;

            if (spriteIndex != null && animatedOut != null) {
                final float u0 = MemoryUtil.memGetFloat(qAddr + 16);
                final float v0 = MemoryUtil.memGetFloat(qAddr + 20);
                spriteIndex.collectIfAnimated(u0, v0, animatedOut);
            }

            // Triangulated as (0, 1, 2) and (2, 3, 0) in CCW winding.
            final float e10x = x1 - x0, e10y = y1 - y0, e10z = z1 - z0;
            final float e20x = x2 - x0, e20y = y2 - y0, e20z = z2 - z0;
            final float n1x = e10y * e20z - e10z * e20y;
            final float n1y = e10z * e20x - e10x * e20z;
            final float n1z = e10x * e20y - e10y * e20x;
            final float len1Sq = n1x * n1x + n1y * n1y + n1z * n1z;

            final float e32x = x3 - x2, e32y = y3 - y2, e32z = z3 - z2;
            final float e02x = x0 - x2, e02y = y0 - y2, e02z = z0 - z2;
            final float n2x = e32y * e02z - e32z * e02y;
            final float n2y = e32z * e02x - e32x * e02z;
            final float n2z = e32x * e02y - e32y * e02x;
            final float len2Sq = n2x * n2x + n2y * n2y + n2z * n2z;

            final float gnx, gny, gnz, gLenSq;
            if (len1Sq >= 1.0e-12f) {
                gnx = n1x; gny = n1y; gnz = n1z; gLenSq = len1Sq;
            } else {
                gnx = n2x; gny = n2y; gnz = n2z; gLenSq = len2Sq;
            }

            if (gLenSq >= 1.0e-12f) {
                final float invLen = (float) (1.0 / Math.sqrt(gLenSq));
                final float ux = gnx * invLen;
                final float uy = gny * invLen;
                final float uz = gnz * invLen;

                // Repair hardcoded (0, 1, 0) normals emitted by LiquidBlockRenderer on side faces.
                final float snx = MemoryUtil.memGetByte(qAddr + 28) / 127.0f;
                final float sny = MemoryUtil.memGetByte(qAddr + 29) / 127.0f;
                final float snz = MemoryUtil.memGetByte(qAddr + 30) / 127.0f;
                final float sLenSq = snx * snx + sny * sny + snz * snz;
                if (sLenSq < 0.01f || (snx * ux + sny * uy + snz * uz) < 0.5f) {
                    final byte bx = packNormalByte(ux);
                    final byte by = packNormalByte(uy);
                    final byte bz = packNormalByte(uz);
                    for (int v = 0; v < 4; v++) {
                        final long nAddr = qAddr + (long) v * VERTEX_BYTES + 28;
                        MemoryUtil.memPutByte(nAddr, bx);
                        MemoryUtil.memPutByte(nAddr + 1, by);
                        MemoryUtil.memPutByte(nAddr + 2, bz);
                    }
                }
            }

            final int bucket = classifyBucket(
                x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3,
                n1x, n1y, n1z, len1Sq, n2x, n2y, n2z, len2Sq, out);
            quadBuckets[q] = bucket;
            out.bucketCounts[bucket]++;
        }

        int cursor = 0;
        for (int b = 0; b < BUCKET_COUNT; b++) {
            bucketOffsets[b] = cursor;
            cursor += out.bucketCounts[b];
        }
        for (int q = 0; q < quadCount; q++) {
            final int b = quadBuckets[q];
            final int dstQuad = bucketOffsets[b]++;
            MemoryUtil.memCopy(
                srcBase + (long) q * BYTES_PER_QUAD,
                scratchAddr + (long) dstQuad * BYTES_PER_QUAD,
                BYTES_PER_QUAD);
        }

        scratchBuf.clear();
        scratchBuf.limit(quadCount * BYTES_PER_QUAD);
        out.output = scratchBuf;
    }

    static int visibleBucketMask(final float camRelX, final float camRelY, final float camRelZ,
        final boolean positiveScale,
        final float negXMax, final float posXMin,
        final float negYMax, final float posYMin,
        final float negZMax, final float posZMin) {
        if (!positiveScale) {
            return ALL_BUCKETS_MASK;
        }
        int mask = 1 << BUCKET_UNASSIGNED;
        if (camRelX < negXMax + VISIBILITY_EPS) mask |= 1 << BUCKET_NEG_X;
        if (camRelX > posXMin - VISIBILITY_EPS) mask |= 1 << BUCKET_POS_X;
        if (camRelY < negYMax + VISIBILITY_EPS) mask |= 1 << BUCKET_NEG_Y;
        if (camRelY > posYMin - VISIBILITY_EPS) mask |= 1 << BUCKET_POS_Y;
        if (camRelZ < negZMax + VISIBILITY_EPS) mask |= 1 << BUCKET_NEG_Z;
        if (camRelZ > posZMin - VISIBILITY_EPS) mask |= 1 << BUCKET_POS_Z;
        return mask;
    }

    private static int classifyBucket(
        final float x0, final float y0, final float z0,
        final float x1, final float y1, final float z1,
        final float x2, final float y2, final float z2,
        final float x3, final float y3, final float z3,
        final float n1x, final float n1y, final float n1z, final float len1Sq,
        final float n2x, final float n2y, final float n2z, final float len2Sq,
        final Result out) {

        final int b1 = len1Sq >= 1.0e-12f ? axisBucket(n1x, n1y, n1z, len1Sq) : -1;
        final int b2 = len2Sq >= 1.0e-12f ? axisBucket(n2x, n2y, n2z, len2Sq) : -1;
        final int bucket;
        if (b1 == -1 && b2 == -1) {
            return BUCKET_UNASSIGNED;
        } else if (b1 == -1) {
            bucket = b2;
        } else if (b2 == -1) {
            bucket = b1;
        } else if (b1 == b2) {
            bucket = b1;
        } else {
            return BUCKET_UNASSIGNED;
        }

        switch (bucket) {
            case BUCKET_NEG_X -> {
                if (maxAbsDiff4(x0, x1, x2, x3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (x0 > out.negXMax) out.negXMax = x0;
                return BUCKET_NEG_X;
            }
            case BUCKET_POS_X -> {
                if (maxAbsDiff4(x0, x1, x2, x3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (x0 < out.posXMin) out.posXMin = x0;
                return BUCKET_POS_X;
            }
            case BUCKET_NEG_Y -> {
                if (maxAbsDiff4(y0, y1, y2, y3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (y0 > out.negYMax) out.negYMax = y0;
                return BUCKET_NEG_Y;
            }
            case BUCKET_POS_Y -> {
                if (maxAbsDiff4(y0, y1, y2, y3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (y0 < out.posYMin) out.posYMin = y0;
                return BUCKET_POS_Y;
            }
            case BUCKET_NEG_Z -> {
                if (maxAbsDiff4(z0, z1, z2, z3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (z0 > out.negZMax) out.negZMax = z0;
                return BUCKET_NEG_Z;
            }
            case BUCKET_POS_Z -> {
                if (maxAbsDiff4(z0, z1, z2, z3) > PLANE_TOLERANCE) return BUCKET_UNASSIGNED;
                if (z0 < out.posZMin) out.posZMin = z0;
                return BUCKET_POS_Z;
            }
            default -> {
                return BUCKET_UNASSIGNED;
            }
        }
    }

    private static int axisBucket(final float nx, final float ny, final float nz, final float lenSq) {
        final float thresholdSq = AXIS_TOLERANCE * AXIS_TOLERANCE * lenSq;
        final float axSq = nx * nx;
        if (axSq >= thresholdSq) {
            return nx < 0.0f ? BUCKET_NEG_X : BUCKET_POS_X;
        }
        final float aySq = ny * ny;
        if (aySq >= thresholdSq) {
            return ny < 0.0f ? BUCKET_NEG_Y : BUCKET_POS_Y;
        }
        final float azSq = nz * nz;
        if (azSq >= thresholdSq) {
            return nz < 0.0f ? BUCKET_NEG_Z : BUCKET_POS_Z;
        }
        return -1;
    }

    private static float maxAbsDiff4(final float a, final float b, final float c, final float d) {
        final float min = Math.min(Math.min(a, b), Math.min(c, d));
        final float max = Math.max(Math.max(a, b), Math.max(c, d));
        return max - min;
    }

    private static byte packNormalByte(final float n) {
        final float clamped = Math.max(-1.0f, Math.min(1.0f, n));
        return (byte) Math.round(clamped * 127.0f);
    }

    private void ensureScratch(final int neededBytes) {
        if (neededBytes <= scratchCapacityBytes && scratchBuf != null) {
            return;
        }
        final int newCap = Math.max(neededBytes, Math.max(64 * 1024, scratchCapacityBytes * 2));
        if (scratchAddr != 0L) {
            MemoryUtil.nmemFree(scratchAddr);
        }
        scratchAddr = MemoryUtil.nmemAlloc(newCap);
        scratchBuf = MemoryUtil.memByteBuffer(scratchAddr, newCap);
        scratchCapacityBytes = newCap;
    }

    @Override
    public void close() {
        if (scratchAddr != 0L) {
            MemoryUtil.nmemFree(scratchAddr);
            scratchAddr = 0L;
            scratchBuf = null;
            scratchCapacityBytes = 0;
        }
    }
}
