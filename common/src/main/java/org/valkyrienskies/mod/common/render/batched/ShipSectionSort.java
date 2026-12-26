package org.valkyrienskies.mod.common.render.batched;

final class ShipSectionSort {

    private ShipSectionSort() {
    }

    static void sortIndices(final int count, final float[] distSq, final int[] indices) {
        if (count <= 1) {
            return;
        }
        if (count <= 32) {
            insertionSort(0, count - 1, distSq, indices);
        } else {
            quicksort(0, count - 1, distSq, indices);
        }
    }

    private static void insertionSort(final int lo, final int hi, final float[] distSq, final int[] indices) {
        for (int i = lo + 1; i <= hi; i++) {
            final int keyIdx = indices[i];
            final float keyDist = distSq[keyIdx];
            int j = i - 1;
            while (j >= lo && distSq[indices[j]] > keyDist) {
                indices[j + 1] = indices[j];
                j--;
            }
            indices[j + 1] = keyIdx;
        }
    }

    private static void quicksort(final int lo, final int hi, final float[] distSq, final int[] indices) {
        if (hi - lo <= 16) {
            insertionSort(lo, hi, distSq, indices);
            return;
        }
        final int mid = (lo + hi) >>> 1;
        final float pivot = distSq[indices[mid]];
        int i = lo;
        int j = hi;
        while (i <= j) {
            while (distSq[indices[i]] < pivot) i++;
            while (distSq[indices[j]] > pivot) j--;
            if (i <= j) {
                final int tmp = indices[i];
                indices[i] = indices[j];
                indices[j] = tmp;
                i++;
                j--;
            }
        }
        if (lo < j) quicksort(lo, j, distSq, indices);
        if (i < hi) quicksort(i, hi, distSq, indices);
    }
}
