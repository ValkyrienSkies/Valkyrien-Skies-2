// What is left of a ship that is part way through a portal, for the two passes that place ships in the world grid. Each
// piece of it is dispatched on its own, with the cuts that bound it: a point is kept where dot(xyz, p) + w >= 0 for all
// of them, p relative to the render origin. A whole ship has none.
//
// VsGpuLightFlood.MAX_CUTS.
const int VS_MAX_CUTS = 16;
uniform int u_CutCount;
uniform vec4 u_Cuts[VS_MAX_CUTS];

// How much of a world-aligned box the cuts leave, 0 to 1. Smooth, so nothing switches on or off as a block slides through.
float vs_keptShare(vec3 centre, vec3 size) {
    float share = 1.0;
    for (int i = 0; i < u_CutCount; i++) {
        float width = max(dot(abs(u_Cuts[i].xyz), size), 1.0e-6);
        share = min(share, 0.5 + (dot(u_Cuts[i].xyz, centre) + u_Cuts[i].w) / width);
    }
    return max(share, 0.0);
}
