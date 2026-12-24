#moj_import <vs_emitter_groups.glsl>
uniform samplerBuffer u_VsShipEmitters;   // texel 2i = vec4(worldXYZ, lightLevel); 2i+1 = rotation quat (unused here)
uniform int u_VsShipEmitterCount;
const int VS_GLOW_EMITTER_CAP = 128;       // per-fragment loop bound (keep <= VsShipEmitterList.MAX_EMITTERS)

const int VS_GLOW_MASK_START = 2082;
const int VS_GLOW_AXIS_TEXELS = 32;

float vs_shipGlowMasked(vec3 worldPos, int count) {
    vec3 lo = texelFetch(u_VsShipEmitters, 2080).xyz;
    vec3 hi = texelFetch(u_VsShipEmitters, 2081).xyz;
    ivec3 bin = clamp(ivec3((worldPos - lo) * 16.0 / (hi - lo)), ivec3(0), ivec3(15));
    float best = 0.0;
    for (int page = 0; page < (count + 63) / 64; ++page) {
        int base = VS_GLOW_MASK_START + page;
        uvec4 mask = uvec4(texelFetch(u_VsShipEmitters, base + 2 * bin.x))
            & uvec4(texelFetch(u_VsShipEmitters, base + VS_GLOW_AXIS_TEXELS + 2 * bin.y))
            & uvec4(texelFetch(u_VsShipEmitters, base + 2 * VS_GLOW_AXIS_TEXELS + 2 * bin.z));
        for (int k = 0; k < 4; k++) {
            uint bits = mask[k];
            while (bits != 0u) {
                uint lowestBit = bits & -bits;
                int index = int(round(log2(float(lowestBit))));
                vec4 e = texelFetch(u_VsShipEmitters, (page * 64 + k * 16 + index) * 2);
                best = max(best, e.w - distance(worldPos, e.xyz));
                bits &= bits - 1u;
            }
        }
    }
    return best;
}

float vs_shipGlowSmooth(vec3 worldPos, vec3 faceNormal) {
    int n = min(u_VsShipEmitterCount, VS_GLOW_EMITTER_CAP);
    float best = 0.0;
    if (n <= 0) return best;
    int mode = vs_emitterBoundsMode(u_VsShipEmitters, worldPos, n);
    if (mode < 0) return best;
    if (mode == 0) {
        if (textureSize(u_VsShipEmitters) >= VS_GLOW_MASK_START + 3 * VS_GLOW_AXIS_TEXELS
            && texelFetch(u_VsShipEmitters, 2049).w == 1.0 && texelFetch(u_VsShipEmitters, 2081).w == float(n)) {
            return vs_shipGlowMasked(worldPos, n);
        }
        for (int i = 0; i < n; i++) {
            vec4 e = texelFetch(u_VsShipEmitters, i * 2);
            best = max(best, e.w - distance(worldPos, e.xyz));
        }
        return best;
    }
    for (int first = 0; first < n; first += 8) {
        if (vs_emitterGroupOutside(u_VsShipEmitters, worldPos, first / 8)) continue;
        for (int i = first; i < min(first + 8, n); i++) {
            vec4 e = texelFetch(u_VsShipEmitters, i * 2);  // xyz = world pos, w = light level
            best = max(best, e.w - distance(worldPos, e.xyz));
        }
    }
    return best;
}
