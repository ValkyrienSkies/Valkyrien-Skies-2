
uniform usamplerBuffer u_VsLightSections;
uniform usamplerBuffer u_VsLightLut;

const float VS_UV_MIN = 1.0 / 32.0;
const float VS_UV_MAX = 31.0 / 32.0;

// Layout per section: [solid bits (732 B = 183 ints)] [light bytes (5832 B = 1458 ints)].
const uint VS_BLOCKS_PER_SECTION = 18u * 18u * 18u;
const uint VS_LIGHT_SIZE_BYTES = VS_BLOCKS_PER_SECTION;
const uint VS_SOLID_SIZE_BYTES = ((VS_BLOCKS_PER_SECTION + 31u) / 32u) * 4u;
const uint VS_SOLID_START_INTS = 0u;
const uint VS_LIGHT_START_INTS = VS_SOLID_SIZE_BYTES / 4u;
const uint VS_SECTION_SIZE_INTS = (VS_SOLID_SIZE_BYTES + VS_LIGHT_SIZE_BYTES) / 4u;

const uint VS_COMPLETELY_SOLID = 0x7FFFFFFu;
const float VS_EPSILON = 1e-5;
const uint VS_LOWER_10_BITS = 0x3FFu;
const uint VS_UPPER_10_BITS = 0xFFF00000u;
const float VS_LIGHT_NORMALIZER = 1.0 / 16.0;

uint vs_indexLut(uint i) { return texelFetch(u_VsLightLut, int(i)).r; }
uint vs_indexLight(uint i) { return texelFetch(u_VsLightSections, int(i)).r; }

bool vs_nextLut(uint base, int coord, out uint next) {
    int start = int(vs_indexLut(base));
    uint size = vs_indexLut(base + 1u);
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = vs_indexLut(base + 2u + uint(idx));
    return false;
}

bool vs_chunkCoordToSectionIndex(ivec3 sectionPos, out uint index) {
    uint first;
    if (vs_nextLut(0u, sectionPos.y, first) || first == 0u) return true;
    uint second;
    if (vs_nextLut(first, sectionPos.x, second) || second == 0u) return true;
    uint sectionIndex;
    if (vs_nextLut(second, sectionPos.z, sectionIndex) || sectionIndex == 0u) return true;
    index = sectionIndex - 1u;
    return false;
}

uvec2 vs_lightAt(uint sectionOffset, uvec3 blockInSectionPos) {
    uint byteOffset = blockInSectionPos.x + blockInSectionPos.z * 18u + blockInSectionPos.y * 18u * 18u;
    uint uintOffset = byteOffset >> 2u;
    uint bitOffset = (byteOffset & 3u) << 3u;
    uint raw = vs_indexLight(sectionOffset + VS_LIGHT_START_INTS + uintOffset);
    uint b = (raw >> bitOffset) & 0xFu;
    uint s = (raw >> (bitOffset + 4u)) & 0xFu;
    return uvec2(b, s);
}

bool vs_isSolid(uint sectionOffset, uvec3 blockInSectionPos) {
    uint bitOffset = blockInSectionPos.x + blockInSectionPos.z * 18u + blockInSectionPos.y * 18u * 18u;
    uint uintOffset = bitOffset >> 5u;
    uint bitInWordOffset = bitOffset & 31u;
    uint word = vs_indexLight(sectionOffset + VS_SOLID_START_INTS + uintOffset);
    return (word & (1u << bitInWordOffset)) != 0u;
}

uint vs_fetchSolid3x3x3(uint sectionOffset, ivec3 blockInSectionPos) {
    uint base = uint(blockInSectionPos.x - 1)
        + uint(blockInSectionPos.z - 1) * 18u + uint(blockInSectionPos.y - 1) * 324u;
    uint ret = 0u;
    // One word supplies three adjacent bits, except at a word boundary.
    #define VS_FETCH_SOLID_ROW(_y, _z, i) { \
        uint cell = base + uint(_y) * 324u + uint(_z) * 18u; \
        uint word = sectionOffset + VS_SOLID_START_INTS + (cell >> 5u); \
        uint shift = cell & 31u; \
        uint row = vs_indexLight(word) >> shift; \
        if (shift > 29u) row |= vs_indexLight(word + 1u) << (32u - shift); \
        ret |= (row & 7u) << uint(i); \
    }
    VS_FETCH_SOLID_ROW(0, 0, 0)  VS_FETCH_SOLID_ROW(0, 1, 3)  VS_FETCH_SOLID_ROW(0, 2, 6)
    VS_FETCH_SOLID_ROW(1, 0, 9)  VS_FETCH_SOLID_ROW(1, 1,12)  VS_FETCH_SOLID_ROW(1, 2,15)
    VS_FETCH_SOLID_ROW(2, 0,18)  VS_FETCH_SOLID_ROW(2, 1,21)  VS_FETCH_SOLID_ROW(2, 2,24)
    return ret;
}

uint[27] vs_fetchLight3x3x3(uint sectionOffset, ivec3 blockInSectionPos, uint solidMask) {
    uint[27] lights;
    uint base = uint(blockInSectionPos.x - 1)
        + uint(blockInSectionPos.z - 1) * 18u + uint(blockInSectionPos.y - 1) * 324u;
    // Read a second word only when these three bytes cross a word boundary.
    #define VS_FETCH_LIGHT_ROW(_y, _z, i) { \
        uint cell = base + uint(_y) * 324u + uint(_z) * 18u; \
        uint word = sectionOffset + VS_LIGHT_START_INTS + (cell >> 2u); \
        uint first = vs_indexLight(word); \
        uint byteInWord = cell & 3u; \
        uvec3 row; \
        if (byteInWord < 2u) { \
            row = uvec3(first) >> (uvec3(byteInWord) + uvec3(0u, 1u, 2u)) * 8u; \
        } else { \
            uint second = vs_indexLight(word + 1u); \
            row = byteInWord == 2u ? uvec3(first >> 16u, first >> 24u, second) \
                : uvec3(first >> 24u, second, second >> 8u); \
        } \
        row &= uvec3(255u); \
        lights[uint(i)] = (row.x & 15u) | ((row.x & 240u) << 6u) \
            | (uint((solidMask & (1u << uint(i))) == 0u) << 20u); \
        lights[uint(i) + 1u] = (row.y & 15u) | ((row.y & 240u) << 6u) \
            | (uint((solidMask & (1u << (uint(i) + 1u))) == 0u) << 20u); \
        lights[uint(i) + 2u] = (row.z & 15u) | ((row.z & 240u) << 6u) \
            | (uint((solidMask & (1u << (uint(i) + 2u))) == 0u) << 20u); \
    }
    VS_FETCH_LIGHT_ROW(0, 0, 0)  VS_FETCH_LIGHT_ROW(0, 1, 3)  VS_FETCH_LIGHT_ROW(0, 2, 6)
    VS_FETCH_LIGHT_ROW(1, 0, 9)  VS_FETCH_LIGHT_ROW(1, 1,12)  VS_FETCH_LIGHT_ROW(1, 2,15)
    VS_FETCH_LIGHT_ROW(2, 0,18)  VS_FETCH_LIGHT_ROW(2, 1,21)  VS_FETCH_LIGHT_ROW(2, 2,24)
    return lights;
}

#define vs_index3x3x3(x, y, z) ((x) + (z) * 3u + (y) * 9u)
#define vs_validCountToAo(validCount) (1.0 - (4.0 - (validCount)) * 0.2)

vec3 vs_lightForDirection(uint[27] lights, vec3 interpolant,
                          uint c00, uint c01, uint c10, uint c11,
                          uint oppositeMask) {
    uint[8] summed;
    #define VS_SUM_CORNER(_x, _y, _z, i) { \
        uint corner = vs_index3x3x3(_x, _y, _z); \
        summed[i] = lights[c00 + corner] + lights[c01 + corner] + lights[c10 + corner] + lights[c11 + corner]; \
    }
    VS_SUM_CORNER(0u, 0u, 0u, 0)
    VS_SUM_CORNER(1u, 0u, 0u, 1)
    VS_SUM_CORNER(0u, 0u, 1u, 2)
    VS_SUM_CORNER(1u, 0u, 1u, 3)
    VS_SUM_CORNER(0u, 1u, 0u, 4)
    VS_SUM_CORNER(1u, 1u, 0u, 5)
    VS_SUM_CORNER(0u, 1u, 1u, 6)
    VS_SUM_CORNER(1u, 1u, 1u, 7)

    vec3[8] adjusted;
    // Every index below is a constant: the corner across the face is i ^ oppositeMask, picked from the three
    // masks there are, and the normalizer from its five values. Read from tables by a runtime index, they lived
    // in local memory, and every ship fragment paid for that whether it took this path or not.
    #define VS_OPPOSITE(i) (oppositeMask == 1u ? summed[(i) ^ 1] : oppositeMask == 2u ? summed[(i) ^ 2] : summed[(i) ^ 4])
    #define VS_NORMALIZER(n) ((n) == 1u ? 1.0 : (n) == 2u ? 1.0/2.0 : (n) == 3u ? 1.0/3.0 : (n) == 4u ? 1.0/4.0 : 0.0)

    #define VS_ADJUST_CORNER(i) { \
        uint corner = (summed[i] & VS_UPPER_10_BITS) == 0u ? VS_OPPOSITE(i) : summed[i]; \
        uint validCount = corner >> 20u; \
        adjusted[i].xy = vec2(corner & VS_LOWER_10_BITS, (corner >> 10u) & VS_LOWER_10_BITS) * VS_NORMALIZER(validCount); \
        adjusted[i].z = float(validCount); \
    }
    VS_ADJUST_CORNER(0) VS_ADJUST_CORNER(1) VS_ADJUST_CORNER(2) VS_ADJUST_CORNER(3)
    VS_ADJUST_CORNER(4) VS_ADJUST_CORNER(5) VS_ADJUST_CORNER(6) VS_ADJUST_CORNER(7)

    vec3 light00 = mix(adjusted[0], adjusted[1], interpolant.x);
    vec3 light01 = mix(adjusted[2], adjusted[3], interpolant.x);
    vec3 light10 = mix(adjusted[4], adjusted[5], interpolant.x);
    vec3 light11 = mix(adjusted[6], adjusted[7], interpolant.x);
    vec3 light0 = mix(light00, light01, interpolant.z);
    vec3 light1 = mix(light10, light11, interpolant.z);
    vec3 light = mix(light0, light1, interpolant.y);

    light.xy = clamp(light.xy * VS_LIGHT_NORMALIZER, VS_UV_MIN, VS_UV_MAX);
    light.z = vs_validCountToAo(light.z);
    return light;
}

struct VsLightAo {
    vec2 light;
    float ao;
};

bool vs_lightFlat(vec3 worldPos, out vec2 light) {
    ivec3 blockPos = ivec3(floor(worldPos));
    uint sectionIndex;
    if (vs_chunkCoordToSectionIndex(blockPos >> 4, sectionIndex)) {
        return false;
    }
    uint sectionOffset = sectionIndex * VS_SECTION_SIZE_INTS;
    ivec3 blockInSectionPos = (blockPos & 0xF) + 1;
    uvec2 raw = vs_lightAt(sectionOffset, uvec3(blockInSectionPos));
    light = clamp(vec2(raw) * VS_LIGHT_NORMALIZER, VS_UV_MIN, VS_UV_MAX);
    return true;
}

bool vs_lightSmooth(vec3 worldPos, vec3 normal, out VsLightAo lightAoOut) {
    ivec3 blockPos = ivec3(floor(worldPos));
    uint lightSectionIndex;
    if (vs_chunkCoordToSectionIndex(blockPos >> 4, lightSectionIndex)) {
        return false;
    }
    uint sectionOffset = lightSectionIndex * VS_SECTION_SIZE_INTS;
    ivec3 blockInSectionPos = (blockPos & 0xF) + 1;

    uint solid = vs_fetchSolid3x3x3(sectionOffset, blockInSectionPos);
    if (solid == VS_COMPLETELY_SOLID) {
        lightAoOut.light = vec2(VS_UV_MIN);
        lightAoOut.ao = vs_validCountToAo(0.0);
        return true;
    }
    uint[27] lights = vs_fetchLight3x3x3(sectionOffset, blockInSectionPos, solid);
    vec3 interpolant = fract(worldPos);

    vec3 lightX;
    if (normal.x > VS_EPSILON) {
        lightX = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(1u, 0u, 0u), vs_index3x3x3(1u, 0u, 1u),
            vs_index3x3x3(1u, 1u, 0u), vs_index3x3x3(1u, 1u, 1u), 1u);
    } else if (normal.x < -VS_EPSILON) {
        lightX = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(0u, 0u, 0u), vs_index3x3x3(0u, 0u, 1u),
            vs_index3x3x3(0u, 1u, 0u), vs_index3x3x3(0u, 1u, 1u), 1u);
    } else {
        lightX = vec3(0.0);
    }

    vec3 lightZ;
    if (normal.z > VS_EPSILON) {
        lightZ = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(0u, 0u, 1u), vs_index3x3x3(0u, 1u, 1u),
            vs_index3x3x3(1u, 0u, 1u), vs_index3x3x3(1u, 1u, 1u), 2u);
    } else if (normal.z < -VS_EPSILON) {
        lightZ = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(0u, 0u, 0u), vs_index3x3x3(0u, 1u, 0u),
            vs_index3x3x3(1u, 0u, 0u), vs_index3x3x3(1u, 1u, 0u), 2u);
    } else {
        lightZ = vec3(0.0);
    }

    vec3 lightY;
    if (normal.y > VS_EPSILON) {
        lightY = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(0u, 1u, 0u), vs_index3x3x3(0u, 1u, 1u),
            vs_index3x3x3(1u, 1u, 0u), vs_index3x3x3(1u, 1u, 1u), 4u);
    } else if (normal.y < -VS_EPSILON) {
        lightY = vs_lightForDirection(lights, interpolant,
            vs_index3x3x3(0u, 0u, 0u), vs_index3x3x3(0u, 0u, 1u),
            vs_index3x3x3(1u, 0u, 0u), vs_index3x3x3(1u, 0u, 1u), 4u);
    } else {
        lightY = vec3(0.0);
    }

    vec3 n2 = normal * normal;
    vec3 lightAo = lightX * n2.x + lightY * n2.y + lightZ * n2.z;
    lightAoOut.light = lightAo.xy;
    lightAoOut.ao = lightAo.z;
    return true;
}
