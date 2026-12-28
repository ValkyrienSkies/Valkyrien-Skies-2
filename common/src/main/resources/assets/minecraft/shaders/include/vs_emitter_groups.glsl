// Group bounds follow the 1024 unchanged emitter entries in the same buffer.
// Return -1 outside all bounds, 1 for group scans, or 0 for the flat scan.
int vs_emitterBoundsMode(samplerBuffer emitters, vec3 worldPos, int count) {
    if (textureSize(emitters) < 2082) return 0;
    vec4 lower = texelFetch(emitters, 2080);
    if (lower.w == 0.0) return 0;
    vec4 upper = texelFetch(emitters, 2081);
    if (upper.w != float(count)) return 0;
    if (any(lessThan(worldPos, lower.xyz)) || any(greaterThan(worldPos, upper.xyz))) return -1;
    return lower.w > 1.5 ? 1 : 0;
}

bool vs_emitterGroupOutside(samplerBuffer emitters, vec3 worldPos, int group) {
    vec4 lower = texelFetch(emitters, 2048 + group * 2);
    if (lower.w == 0.0) return false;
    vec3 upper = texelFetch(emitters, 2049 + group * 2).xyz;
    return any(lessThan(worldPos, lower.xyz)) || any(greaterThan(worldPos, upper));
}

vec3 vs_emitterLocal(vec4 q, vec3 v) {
    vec3 axis = -q.xyz;
    return v + 2.0 * cross(axis, cross(axis, v) + q.w * v);
}

float vs_emitterSample(samplerBuffer emitters, vec3 worldPos, int index) {
    vec4 e = texelFetch(emitters, index * 2);
#ifdef VS_EMITTER_MANHATTAN
    vec3 d = abs(vs_emitterLocal(texelFetch(emitters, index * 2 + 1), worldPos - e.xyz));
    return e.w - (d.x + d.y + d.z);
#else
    return e.w - distance(worldPos, e.xyz);
#endif
}

int vs_emitterMaskOffset(samplerBuffer emitters, vec3 worldPos, int count) {
    if (count < 16 || textureSize(emitters) < 2178 || texelFetch(emitters, 2081).w != float(count)) return -1;
    float flag = texelFetch(emitters, 2049).w;
    if (flag == 1.0) return 0;
    vec3 relative = worldPos - texelFetch(emitters, 0).xyz;
    if (flag == 3.0) {
        relative = vs_emitterLocal(texelFetch(emitters, 1), relative);
    } else {
#ifdef VS_EMITTER_MANHATTAN
        return -1;
#else
        if (flag != 2.0) return -1;
#endif
    }
    vec3 cell = (relative - texelFetch(emitters, 2082).xyz) * texelFetch(emitters, 2083).xyz;
    if (any(lessThan(cell, vec3(0.0))) || any(greaterThanEqual(cell, vec3(4.0, 2.0, 4.0)))) return -1;
    ivec3 i = ivec3(cell);
    return 2084 + 2 * (i.x + 4 * (i.y + 2 * i.z));
}

float vs_emitterMasked(samplerBuffer emitters, vec3 worldPos, int count, int offset) {
    ivec3 bin = ivec3(0);
    if (offset == 0) {
        vec3 lo = texelFetch(emitters, 2080).xyz;
        vec3 hi = texelFetch(emitters, 2081).xyz;
        bin = clamp(ivec3((worldPos - lo) * 16.0 / (hi - lo)), ivec3(0), ivec3(15));
    }
    float best = 0.0;
    for (int page = 0; page < (count + 63) / 64; ++page) {
        uvec4 mask;
        if (offset == 0) {
            mask = uvec4(texelFetch(emitters, 2082 + page + 2 * bin.x))
                & uvec4(texelFetch(emitters, 2114 + page + 2 * bin.y))
                & uvec4(texelFetch(emitters, 2146 + page + 2 * bin.z));
        } else {
            mask = uvec4(texelFetch(emitters, offset + page));
        }
        for (int k = 0; k < 4; k++) {
            uint bits = mask[k];
            while (bits != 0u) {
                uint lowestBit = bits & -bits;
                int index = page * 64 + k * 16 + int(round(log2(float(lowestBit))));
                best = max(best, vs_emitterSample(emitters, worldPos, index));
                bits &= bits - 1u;
            }
        }
    }
    return best;
}

float vs_emitterLight(samplerBuffer emitters, vec3 worldPos, int count) {
    int n = min(count, 128);
    float best = 0.0;
    if (n <= 0) return best;
    int mode = vs_emitterBoundsMode(emitters, worldPos, n);
    if (mode < 0) return best;
    if (mode == 0) {
        int offset = vs_emitterMaskOffset(emitters, worldPos, n);
        if (offset >= 0) return vs_emitterMasked(emitters, worldPos, n, offset);
        for (int i = 0; i < n; i++) {
            best = max(best, vs_emitterSample(emitters, worldPos, i));
        }
        return best;
    }
    for (int first = 0; first < n; first += 8) {
        if (vs_emitterGroupOutside(emitters, worldPos, first / 8)) continue;
        for (int i = first; i < min(first + 8, n); i++) {
            best = max(best, vs_emitterSample(emitters, worldPos, i));
        }
    }
    return best;
}
