// The compute flood, sampled at a point (IrisTerrainLightingShader, vertex stage): ship light by the VS chunk shaders'
// own trilinear rule (vsf_floodTrilinear), and the world light ships take away. A shader pack's terrain program
// settles its light coordinate per vertex, so this fetches the taps itself.
#import <valkyrienskies:include/vs_flood_sections.glsl>
// 0 when the flood could not be produced this frame: then there is no ship light from it at all.
uniform int u_VsFloodGridValid;

// Where a face at worldPos takes its light from: half a block out, or for one inside its block, like the surface of water,
// the middle of that block (see vsf_deficitVanilla).
vec3 vs_irisLightPoint(vec3 worldPos, vec3 normal) {
    vec3 a = abs(normal);
    int axis = a.x >= a.y && a.x >= a.z ? 0 : (a.y >= a.z ? 1 : 2);
    worldPos[axis] = floor(worldPos[axis] + sign(normal[axis]) * 0.03) + 0.5;
    return worldPos;
}

// The world block light (.x) and sky light (.y) ships take away at worldPos, in levels: the flood's deficit planes
// by the same trilinear rule. Zero where nothing is tracked, and wherever no ship blocks anything.
vec2 vs_irisFloodDeficitTrilinear(vec3 worldPos) {
    vec3 p = worldPos - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    uint baseSection;
    if (!vsf_section(base >> 4, baseSection)) return vec2(0.0);
    // Taps in the open, and by the share of them hull fills: a cell a ship's hull fills is no sample of the air beside it
    // and is left out like terrain, but where hull is all there is, over the point, that is the shadow (see
    // vsf_deficitVanilla). Continuous as the hull moves.
    vec2 acc = vec2(0.0), accHull = vec2(0.0);
    float weight = 0.0, weightHull = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 step = ivec3(i & 1, (i >> 1) & 1, (i >> 2) & 1);
        vec3 w3 = mix(vec3(1.0) - f, f, vec3(step));
        float w = w3.x * w3.y * w3.z;
        if (w <= 0.0) continue;
        ivec3 tap = base + step;
        uint sectionOffset;
        if (!vsf_section(tap >> 4, sectionOffset)) continue;
        ivec3 local = (tap & 15) + 1;
        if (vsf_solidAt(sectionOffset, local)) continue;
        uint bit = uint(local.x) + uint(local.z) * 18u + uint(local.y) * 324u;
        uint coverage = (texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_COVERAGE_START_INTS + (bit >> 3u))).r >> ((bit & 7u) << 2u)) & 15u;
        float hull = w * float(coverage) * (1.0 / 15.0);
        uint shift = (bit & 3u) << 3u;
        uint block = texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_DEFICIT_START_INTS + (bit >> 2u))).r;
        uint sky = texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_SKY_DEFICIT_START_INTS + (bit >> 2u))).r;
        vec2 deficit = vec2(float((block >> shift) & 0xFFu), float((sky >> shift) & 0xFFu)) * (1.0 / 16.0);
        acc += (w - hull) * deficit;
        weight += w - hull;
        accHull += hull * deficit;
        weightHull += hull;
    }
    if (weight + weightHull <= 0.0) return vec2(0.0);
    float under = smoothstep(0.5, 1.0, weightHull / (weight + weightHull));
    return (acc + under * accHull) / max(weight + under * weightHull, 1.0e-4);
}
