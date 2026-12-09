package org.valkyrienskies.mod.common.config

/** How ship AO shades a surface near more ships than its three AO slots hold (a crowd); see VSGameConfig.shipAoMerging. */
enum class ShipAoMerging {
    /** The ships no slot holds are traced voxel by voxel in both passes: a crowd shades exactly like one ship. */
    EXACT,
    /**
     * They are traced in the first pass only, and each of their voxels darkens its corner cells in full instead of
     * only where another block shares the corner. Under half the cost; a crowd ship's lone block corners shade up to
     * about 0.05 darker than exact.
     */
    FAST,
    /** Not traced: only the three slot ships shade the surface. */
    OFF
}
