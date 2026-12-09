// The compute flood, sampled at a point (IrisTerrainLightingShader, vertex stage): ship light by the VS chunk shaders'
// own trilinear rule (vsf_floodTrilinear), and the world light ships take away. A shader pack's terrain program
// settles its light coordinate per vertex, so this fetches the taps itself.
#import <valkyrienskies:include/vs_flood_sections.glsl>
// 0 when the flood could not be produced this frame: then there is no ship light from it at all.
uniform int u_VsFloodGridValid;

// The world block light (.x) and sky light (.y) ships take away at worldPos, in levels: the flood's deficit planes
// by the same trilinear rule. Zero where nothing is tracked, and wherever no ship blocks anything.
vec2 vs_irisFloodDeficitTrilinear(vec3 worldPos) {
    vec3 p = worldPos - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    uint baseSection;
    if (!vsf_section(base >> 4, baseSection)) return vec2(0.0);
    vec2 acc = vec2(0.0);
    float weight = 0.0;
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
        // Weighted by how open the tap's cell is: a cell a ship's hull fills is no more a sample of the air around
        // it than a terrain block is, and is left out the same way, continuously as the hull moves.
        uint coverage = (texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_COVERAGE_START_INTS + (bit >> 3u))).r >> ((bit & 7u) << 2u)) & 15u;
        w *= 1.0 - float(coverage) * (1.0 / 15.0);
        if (w <= 0.0) continue;
        uint shift = (bit & 3u) << 3u;
        uint block = texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_DEFICIT_START_INTS + (bit >> 2u))).r;
        uint sky = texelFetch(u_VsWorldFromShipSections,
            int(sectionOffset + VSF_SKY_DEFICIT_START_INTS + (bit >> 2u))).r;
        acc += w * vec2(float((block >> shift) & 0xFFu), float((sky >> shift) & 0xFFu)) * (1.0 / 16.0);
        weight += w;
    }
    return weight > 0.0 ? acc / weight : vec2(0.0);
}
