package org.valkyrienskies.mod.common.render.batched;

import java.util.Arrays;

final class QuadArenaAllocator {

    private int capacityQuads;
    private int usedQuads;

    private int[] freeStarts = new int[16];
    private int[] freeLengths = new int[16];
    private int freeCount = 0;

    QuadArenaAllocator(final int initialCapacityQuads) {
        reset(initialCapacityQuads, 0);
    }

    static int roundedCapacity(final int quadCount) {
        if (quadCount <= 16) {
            return 16;
        }
        return (quadCount + (quadCount >> 2) + 15) & ~15;
    }

    static boolean canReuseInPlace(final int currentCapacityQuads, final int newQuadCount) {
        return newQuadCount <= currentCapacityQuads
            && currentCapacityQuads <= Math.max(64, newQuadCount * 4);
    }

    int capacityQuads() {
        return capacityQuads;
    }

    int usedQuads() {
        return usedQuads;
    }

    int totalFreeQuads() {
        int sum = 0;
        for (int i = 0; i < freeCount; i++) {
            sum += freeLengths[i];
        }
        return sum;
    }

    void reset(final int newCapacityQuads, final int tailUsedQuads) {
        this.capacityQuads = Math.max(0, newCapacityQuads);
        this.usedQuads = Math.max(0, tailUsedQuads);
        this.freeCount = 0;
        if (tailUsedQuads < newCapacityQuads) {
            freeStarts[0] = tailUsedQuads;
            freeLengths[0] = newCapacityQuads - tailUsedQuads;
            freeCount = 1;
        }
    }

    int allocate(final int quads) {
        if (quads <= 0) {
            return 0;
        }
        for (int i = 0; i < freeCount; i++) {
            final int len = freeLengths[i];
            if (len >= quads) {
                final int start = freeStarts[i];
                if (len == quads) {
                    removeFreeBlock(i);
                } else {
                    freeStarts[i] = start + quads;
                    freeLengths[i] = len - quads;
                }
                usedQuads += quads;
                return start;
            }
        }
        return -1;
    }

    void free(final int startQuad, final int quads) {
        if (quads <= 0) {
            return;
        }
        usedQuads -= quads;
        final int idx = findInsertIndex(startQuad);
        final boolean mergeLeft = idx > 0 && freeStarts[idx - 1] + freeLengths[idx - 1] == startQuad;
        final boolean mergeRight = idx < freeCount && startQuad + quads == freeStarts[idx];

        if (mergeLeft && mergeRight) {
            freeLengths[idx - 1] += quads + freeLengths[idx];
            removeFreeBlock(idx);
        } else if (mergeLeft) {
            freeLengths[idx - 1] += quads;
        } else if (mergeRight) {
            freeStarts[idx] = startQuad;
            freeLengths[idx] += quads;
        } else {
            insertFreeBlock(idx, startQuad, quads);
        }
    }

    private int findInsertIndex(final int startQuad) {
        int lo = 0;
        int hi = freeCount;
        while (lo < hi) {
            final int mid = (lo + hi) >>> 1;
            if (freeStarts[mid] < startQuad) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private void insertFreeBlock(final int idx, final int start, final int length) {
        if (freeCount == freeStarts.length) {
            final int newLen = freeStarts.length * 2;
            freeStarts = Arrays.copyOf(freeStarts, newLen);
            freeLengths = Arrays.copyOf(freeLengths, newLen);
        }
        if (idx < freeCount) {
            System.arraycopy(freeStarts, idx, freeStarts, idx + 1, freeCount - idx);
            System.arraycopy(freeLengths, idx, freeLengths, idx + 1, freeCount - idx);
        }
        freeStarts[idx] = start;
        freeLengths[idx] = length;
        freeCount++;
    }

    private void removeFreeBlock(final int idx) {
        final int tail = freeCount - idx - 1;
        if (tail > 0) {
            System.arraycopy(freeStarts, idx + 1, freeStarts, idx, tail);
            System.arraycopy(freeLengths, idx + 1, freeLengths, idx, tail);
        }
        freeCount--;
    }
}
