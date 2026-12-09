package org.valkyrienskies.mod.common.config

/** How ship AO passes from its per-pixel tier to its per-vertex one; see VSGameConfig.shipAoLodTransition. */
enum class ShipAoLodTransition {
    /** DITHER under a shader pack with temporal anti-aliasing, CROSSFADE otherwise. */
    AUTO,
    /** Each pixel in a band takes one tier at random, a new pattern every frame; needs TAA to blend it. */
    DITHER,
    /** Regions switch tier with hysteresis and fade between the two over a few frames. */
    CROSSFADE
}
