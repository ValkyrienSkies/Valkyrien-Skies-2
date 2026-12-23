#version 330 core

// VS ship chunk fragment shader. The VS lighting, biome and AO logic is the same for every Sodium generation;
// only the interface with Sodium differs (see the vertex shader): 0.9 takes fog from the u_Globals block with
// both distance metrics plus the section fade, samples the atlas through Sodium's nearest/RGSS filters rather
// than a mip-biased texture() call, and unpacks the alpha cutoff from the material bits here.

#import <sodium:include/fog.glsl>
#ifdef VS_SODIUM_09
#import <sodium:include/globals.glsl>
#import <sodium:include/chunk_material.glsl>
#endif

in vec4 v_Color;            // RGB = sodium-baked vertex color; .a = AO (decoded in VSH)
in vec2 v_TexCoord;
#ifdef VS_SODIUM_09
in vec2 v_FragDistance;     // cylindrical (.x) and spherical (.y) distance from the camera
in float v_FadeFactor;
#else
in float v_FragDistance;
in float v_MaterialMipBias;
in float v_MaterialAlphaCutoff;
#endif
in vec2 v_BakedLightCoord;   // _vert_tex_light_coord (baked from shipyard storage)
#ifdef VS_SODIUM_09
flat in uint v_Material;
#endif
// One varying for the three: the busiest programs have none to spare.
flat in ivec3 v_QuadFlags;
#define v_ResolverType v_QuadFlags.x  // 0 none, 1 grass, 2 foliage, 3 water
#define v_IsShaded v_QuadFlags.y      // 0 unshaded (skip directional shade), 1 shaded
#define v_IsFullbright v_QuadFlags.z  // 1 if the quad was tagged emissive in its source model JSON
in vec3 v_VertexBiomeTint;   // rasterizer-blended world biome RGB, vec3(1.0) on non-biome quads
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
in vec3 v_CameraRelWorldPos; // camera-relative WORLD pos; +u_VsRenderOrigin == absolute world pos
#endif
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_SHADE) || defined(VS_SHIP_ON_SHIP)
flat in vec3 v_WorldNormal;  // world-space surface normal recovered from face slot in the VSH
#endif

uniform sampler2D u_BlockTex;
uniform sampler2D u_LightTex;

#ifndef VS_SODIUM_09
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
#endif

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
uniform ivec3 u_VsRenderOrigin;
#endif
#ifdef VS_DYNAMIC_LIGHT
uniform usamplerBuffer u_VsLightSections;
uniform usamplerBuffer u_VsLightLut;
#endif
#ifdef VS_SHIP_ON_SHIP
#ifndef VS_SODIUM_09
// Use the shared shadow boxes when ships affect world lighting.
// The shadow map stands in where the flood does not carry sky light; a program without it builds in a tenth of the time.
#ifdef VS_SHIP_SHADOW_MAP
#import <valkyrienskies:include/ship_shadows.glsl>
#endif
#import <valkyrienskies:include/emitter_groups.glsl>
#endif
// Per-frame ship-emitter list. TWO RGBA32F texels per emitter:
//   texel 2i:   vec4(worldX, worldY, worldZ, lightLevel)
//   texel 2i+1: vec4(qx, qy, qz, qw)   ship-to-world rotation quaternion
// Manhattan distance is taken in the emitter's owning-ship local frame (offset rotated by q^-1) so the
// octahedral light bubble rotates with the hull.
uniform samplerBuffer u_VsShipEmitters;
uniform int u_VsShipEmitterCount;

// Inverse-rotate v by quaternion q (apply q^-1 = (-q.xyz, q.w) to v) so the SDF / distance metrics line
// up with the owning ship's axes.
vec3 vs_sosQuatRotateInv(vec4 q, vec3 v) {
    vec3 qNeg = -q.xyz;
    return v + 2.0 * cross(qNeg, cross(qNeg, v) + q.w * v);
}
#endif

#ifdef VS_TERRAIN_MASK
uniform int vs_MaskMode;     // what to write instead of a colour: 1 full coverage, 2 the surface's opacity
#endif
#ifdef VS_NATIVE_PIECE
#import <minecraft:include/vs_native_piece.glsl>
#endif
#ifdef VS_MATERIAL_TERRAIN
#import <minecraft:include/vs_ship_materials.glsl>
#endif

out vec4 fragColor;

#define MINECRAFT_LIGHT_X (0.6)
#define MINECRAFT_LIGHT_Z (0.8)
#define MINECRAFT_LIGHT_Y (0.5)

// from Flywheel/common/src/backend/resources/assets/flywheel/flywheel/internal/diffuse.glsl
float vanillaShadeFromNormal(vec3 normal) {
    vec3 n2 = normal * normal * vec3(.6, .25, .8);
#ifdef VS_SODIUM_09
    return min(n2.x + n2.y * (3. + normal.y) + n2.z, 1.);
#else
    float shade = min(n2.x + n2.y * (3. + normal.y) + n2.z, 1.);
    return shade;
#endif
}

#ifdef VS_SODIUM_09
// ===== Atlas sampling ========================================================
// Copied from Sodium 0.9's own chunk FSH so the ship surface filters identically to the world's. 0.5
// took a mip bias per material; 0.9 replaced that with an explicit nearest reconstruction plus optional
// rotated-grid supersampling, both driven by u_TexelSize / u_UseRGSS from the globals block.

vec4 vs_sampleNearest(sampler2D sampler, vec2 uv, vec2 pixelSize, vec2 du, vec2 dv, vec2 texelScreenSize) {
    vec2 uvTexelCoords = uv / pixelSize;
    vec2 texelCenter = round(uvTexelCoords) - 0.5f;
    vec2 texelOffset = uvTexelCoords - texelCenter;

    texelOffset = (texelOffset - 0.5f) * pixelSize / texelScreenSize + 0.5f;
    texelOffset = clamp(texelOffset, 0.0f, 1.0f);

    uv = (texelCenter + texelOffset) * pixelSize;
    return textureGrad(sampler, uv, du, dv);
}

vec4 vs_sampleNearest(sampler2D source, vec2 uv, vec2 pixelSize) {
    vec2 du = dFdx(uv);
    vec2 dv = dFdy(uv);
    vec2 texelScreenSize = sqrt(du * du + dv * dv);
    return vs_sampleNearest(source, uv, pixelSize, du, dv, texelScreenSize);
}

vec4 vs_sampleRGSS(sampler2D source, vec2 uv, vec2 pixelSize) {
    vec2 du = dFdx(uv);
    vec2 dv = dFdy(uv);

    vec2 texelScreenSize = sqrt(du * du + dv * dv);
    float maxTexelSize = max(texelScreenSize.x, texelScreenSize.y);

    float minPixelSize = min(pixelSize.x, pixelSize.y);

    float transitionStart = minPixelSize * 1.0;
    float transitionEnd = minPixelSize * 2.0;
    float blendFactor = smoothstep(transitionStart, transitionEnd, maxTexelSize);

    float duLength = length(du);
    float dvLength = length(dv);
    float minDerivative = min(duLength, dvLength);
    float maxDerivative = max(duLength, dvLength);

    float effectiveDerivative = sqrt(minDerivative * maxDerivative);

    float mipLevelExact = max(0.0, log2(effectiveDerivative / minPixelSize));

    const vec2 offsets[4] = vec2[](
    vec2(0.125, 0.375),
    vec2(-0.125, -0.375),
    vec2(0.375, -0.125),
    vec2(-0.375, 0.125)
    );

    vec4 rgssColor = vec4(0.0);
    for (int i = 0; i < 4; ++i) {
        vec2 sampleUV = uv + offsets[i] * pixelSize;
        rgssColor += textureLod(source, sampleUV, mipLevelExact);
    }
    rgssColor *= 0.25;

    vec4 nearestColor = vs_sampleNearest(source, uv, pixelSize, du, dv, texelScreenSize);

    return mix(nearestColor, rgssColor, blendFactor);
}

// MC's lightmap texture uses GL's default GL_REPEAT wrap; at UV=0 a LINEAR sample blends pixel 15
// (bright) into pixel 0 (dark), giving the wrong color for sky=0 in caves. Clamp to pixel-center range
// to match sodium's baked vertex format (which clamps the packed light byte to [8, 248] for the same
// reason). Outside the VS_DYNAMIC_LIGHT block because the off-path still needs to clamp
// v_BakedLightCoord with these bounds.
#else
// MC's lightmap texture uses GL's default GL_REPEAT wrap; at UV=0 a LINEAR
// sample blends pixel 15 (bright) into pixel 0 (dark), giving the wrong color
// for sky=0 in caves. Clamp to pixel-center range to match sodium's baked
// vertex format (which clamps the packed light byte to [8, 248] for the same
// reason). Outside the VS_DYNAMIC_LIGHT block because the off-path still
// needs to clamp v_BakedLightCoord with these bounds.
#endif
#import <valkyrienskies:include/light_coord.glsl>
const float VS_UV_MIN = 1.0 / 32.0;
const float VS_UV_MAX = 31.0 / 32.0;

#ifdef VS_DYNAMIC_LIGHT
// ===== Flywheel-style smooth light + AO ======================================
// Layout matches Flywheel's light_lut.glsl: each section is
//   [solid bits (732 B = 183 ints)] [light bytes (5832 B = 1458 ints)]
// for a total of 6564 bytes / 1641 ints per section. Solid bit + light byte at the same in-section
// position N use the same offset formula below.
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
#ifndef VS_SODIUM_09
    uint base = uint(blockInSectionPos.x - 1)
        + uint(blockInSectionPos.z - 1) * 18u + uint(blockInSectionPos.y - 1) * 324u;
#endif
    uint ret = 0u;
#ifdef VS_SODIUM_09
    #define VS_FETCH_SOLID(x, y, z, i) { \
        bool flag = vs_isSolid(sectionOffset, uvec3(blockInSectionPos + ivec3(x, y, z))); \
        ret |= uint(flag) << uint(i); \
#else
    // One word supplies three adjacent bits, except at a word boundary.
    #define VS_FETCH_SOLID_ROW(_y, _z, i) { \
        uint cell = base + uint(_y) * 324u + uint(_z) * 18u; \
        uint word = sectionOffset + VS_SOLID_START_INTS + (cell >> 5u); \
        uint shift = cell & 31u; \
        uint row = vs_indexLight(word) >> shift; \
        if (shift > 29u) row |= vs_indexLight(word + 1u) << (32u - shift); \
        ret |= (row & 7u) << uint(i); \
#endif
    }
#ifdef VS_SODIUM_09
    VS_FETCH_SOLID(-1, -1, -1, 0)  VS_FETCH_SOLID(0, -1, -1, 1)  VS_FETCH_SOLID(1, -1, -1, 2)
    VS_FETCH_SOLID(-1, -1,  0, 3)  VS_FETCH_SOLID(0, -1,  0, 4)  VS_FETCH_SOLID(1, -1,  0, 5)
    VS_FETCH_SOLID(-1, -1,  1, 6)  VS_FETCH_SOLID(0, -1,  1, 7)  VS_FETCH_SOLID(1, -1,  1, 8)
    VS_FETCH_SOLID(-1,  0, -1, 9)  VS_FETCH_SOLID(0,  0, -1,10)  VS_FETCH_SOLID(1,  0, -1,11)
    VS_FETCH_SOLID(-1,  0,  0,12)  VS_FETCH_SOLID(0,  0,  0,13)  VS_FETCH_SOLID(1,  0,  0,14)
    VS_FETCH_SOLID(-1,  0,  1,15)  VS_FETCH_SOLID(0,  0,  1,16)  VS_FETCH_SOLID(1,  0,  1,17)
    VS_FETCH_SOLID(-1,  1, -1,18)  VS_FETCH_SOLID(0,  1, -1,19)  VS_FETCH_SOLID(1,  1, -1,20)
    VS_FETCH_SOLID(-1,  1,  0,21)  VS_FETCH_SOLID(0,  1,  0,22)  VS_FETCH_SOLID(1,  1,  0,23)
    VS_FETCH_SOLID(-1,  1,  1,24)  VS_FETCH_SOLID(0,  1,  1,25)  VS_FETCH_SOLID(1,  1,  1,26)
#else
    VS_FETCH_SOLID_ROW(0, 0, 0)  VS_FETCH_SOLID_ROW(0, 1, 3)  VS_FETCH_SOLID_ROW(0, 2, 6)
    VS_FETCH_SOLID_ROW(1, 0, 9)  VS_FETCH_SOLID_ROW(1, 1,12)  VS_FETCH_SOLID_ROW(1, 2,15)
    VS_FETCH_SOLID_ROW(2, 0,18)  VS_FETCH_SOLID_ROW(2, 1,21)  VS_FETCH_SOLID_ROW(2, 2,24)
#endif
    return ret;
}

uint[27] vs_fetchLight3x3x3(uint sectionOffset, ivec3 blockInSectionPos, uint solidMask) {
    uint[27] lights;
#ifdef VS_SODIUM_09
    #define VS_FETCH_LIGHT(_x, _y, _z, i) { \
        uvec2 light = vs_lightAt(sectionOffset, uvec3(blockInSectionPos + ivec3(_x, _y, _z))); \
        lights[i] = (light.x) | ((light.y) << 10u) | (uint((solidMask & (1u << uint(i))) == 0u) << 20u); \
#else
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
#endif
    }
#ifdef VS_SODIUM_09
    VS_FETCH_LIGHT(-1, -1, -1, 0)  VS_FETCH_LIGHT(0, -1, -1, 1)  VS_FETCH_LIGHT(1, -1, -1, 2)
    VS_FETCH_LIGHT(-1, -1,  0, 3)  VS_FETCH_LIGHT(0, -1,  0, 4)  VS_FETCH_LIGHT(1, -1,  0, 5)
    VS_FETCH_LIGHT(-1, -1,  1, 6)  VS_FETCH_LIGHT(0, -1,  1, 7)  VS_FETCH_LIGHT(1, -1,  1, 8)
    VS_FETCH_LIGHT(-1,  0, -1, 9)  VS_FETCH_LIGHT(0,  0, -1,10)  VS_FETCH_LIGHT(1,  0, -1,11)
    VS_FETCH_LIGHT(-1,  0,  0,12)  VS_FETCH_LIGHT(0,  0,  0,13)  VS_FETCH_LIGHT(1,  0,  0,14)
    VS_FETCH_LIGHT(-1,  0,  1,15)  VS_FETCH_LIGHT(0,  0,  1,16)  VS_FETCH_LIGHT(1,  0,  1,17)
    VS_FETCH_LIGHT(-1,  1, -1,18)  VS_FETCH_LIGHT(0,  1, -1,19)  VS_FETCH_LIGHT(1,  1, -1,20)
    VS_FETCH_LIGHT(-1,  1,  0,21)  VS_FETCH_LIGHT(0,  1,  0,22)  VS_FETCH_LIGHT(1,  1,  0,23)
    VS_FETCH_LIGHT(-1,  1,  1,24)  VS_FETCH_LIGHT(0,  1,  1,25)  VS_FETCH_LIGHT(1,  1,  1,26)
#else
    VS_FETCH_LIGHT_ROW(0, 0, 0)  VS_FETCH_LIGHT_ROW(0, 1, 3)  VS_FETCH_LIGHT_ROW(0, 2, 6)
    VS_FETCH_LIGHT_ROW(1, 0, 9)  VS_FETCH_LIGHT_ROW(1, 1,12)  VS_FETCH_LIGHT_ROW(1, 2,15)
    VS_FETCH_LIGHT_ROW(2, 0,18)  VS_FETCH_LIGHT_ROW(2, 1,21)  VS_FETCH_LIGHT_ROW(2, 2,24)
#endif
    return lights;
}

#ifndef VS_SODIUM_09
// Whether the 27 light bytes around a block are all the same, and which. Stops at the first row that is not.
bool vs_uniformLight3x3x3(uint sectionOffset, ivec3 blockInSectionPos, out uint light) {
    uint base = sectionOffset + VS_LIGHT_START_INTS;
    uint first = uint(blockInSectionPos.x - 1)
        + uint(blockInSectionPos.z - 1) * 18u + uint(blockInSectionPos.y - 1) * 324u;
    light = (vs_indexLight(base + (first >> 2u)) >> ((first & 3u) << 3u)) & 255u;
    uint wanted = light * 0x010101u;
    for (uint i = 0u; i < 9u; i++) {
        uint cell = first + (i / 3u) * 324u + (i % 3u) * 18u;
        uint shift = (cell & 3u) << 3u;
        uint row = vs_indexLight(base + (cell >> 2u)) >> shift;
        if (shift > 8u) row |= vs_indexLight(base + (cell >> 2u) + 1u) << (32u - shift);
        if ((row & 0xFFFFFFu) != wanted) return false;
    }
    return true;
}
#endif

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

    light.xy = clamp(light.xy * VS_LIGHT_NORMALIZER + VS_LIGHT_COORD_OFFSET, VS_UV_MIN, VS_UV_MAX);
    light.z = vs_validCountToAo(light.z);
    return light;
}

struct VsLightAo {
    vec2 light;
    float ao;
};

// Single-block world-light lookup at worldPos. Used as a fallback so we can still get the correct
// sky-light (e.g. 0 in a cave) when the smooth lookup can't run — without this, callers fall back to the
// shipyard's baked sky-light, which is ~max because the shipyard is an open-sky void.
bool vs_lightFlat(vec3 worldPos, out vec2 light) {
    ivec3 blockPos = ivec3(floor(worldPos));
    uint sectionIndex;
    if (vs_chunkCoordToSectionIndex(blockPos >> 4, sectionIndex)) {
        return false;
    }
    uint sectionOffset = sectionIndex * VS_SECTION_SIZE_INTS;
    ivec3 blockInSectionPos = (blockPos & 0xF) + 1;
    uvec2 raw = vs_lightAt(sectionOffset, uvec3(blockInSectionPos));
    light = clamp(vec2(raw) * VS_LIGHT_NORMALIZER + VS_LIGHT_COORD_OFFSET, VS_UV_MIN, VS_UV_MAX);
    return true;
}

// The smooth light and AO at worldPos from its 27-block neighbourhood. False when no tracked section holds it.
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
#ifndef VS_SODIUM_09
    // In the open all 27 blocks are air under the same light, and every average of them is that light.
    uint flatLight;
    if (solid == 0u && vs_uniformLight3x3x3(sectionOffset, blockInSectionPos, flatLight)) {
        lightAoOut.light = clamp(vec2(flatLight & 15u, flatLight >> 4u) * VS_LIGHT_NORMALIZER + VS_LIGHT_COORD_OFFSET, VS_UV_MIN, VS_UV_MAX);
        lightAoOut.ao = 1.0;
        return true;
    }
#endif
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
#endif // VS_DYNAMIC_LIGHT

#ifdef VS_SHIP_ON_SHIP
// ===== Ship-on-ship: distance-attenuated emitter list ====================
// Loop bound for the per-fragment emitter scan. Should be <= VsShipEmitterList.MAX_EMITTERS; 128 covers
// most real ship setups.
const int VS_SOS_EMITTER_LOOP_CAP = 128;

// Max distance-attenuated contribution from any ship emitter (incl. own ship) at this fragment's world
// position. Manhattan falloff is taken in the emitter's owning-ship frame so the octahedral light bubble
// rotates with the hull.
float vs_sosEmitterLight(vec3 worldPos) {
    float maxLight = 0.0;
    int n = min(u_VsShipEmitterCount, VS_SOS_EMITTER_LOOP_CAP);
#ifdef VS_SODIUM_09
    for (int i = 0; i < n; i++) {
        vec4 e = texelFetch(u_VsShipEmitters, i * 2);
        vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
        vec3 offset_ship = vs_sosQuatRotateInv(q, worldPos - e.xyz);
        float dist = abs(offset_ship.x) + abs(offset_ship.y) + abs(offset_ship.z);
        float light = max(0.0, e.w - dist);
        maxLight = max(maxLight, light);
#else
    if (n <= 0) return maxLight;
    int mode = vs_emitterBoundsMode(u_VsShipEmitters, worldPos, n);
    if (mode < 0) return maxLight;
    if (mode == 0) {
        for (int i = 0; i < n; i++) {
            vec4 e = texelFetch(u_VsShipEmitters, i * 2);
            vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
            vec3 offset_ship = vs_sosQuatRotateInv(q, worldPos - e.xyz);
            float dist = abs(offset_ship.x) + abs(offset_ship.y) + abs(offset_ship.z);
            float light = max(0.0, e.w - dist);
            maxLight = max(maxLight, light);
        }
        return maxLight;
    }
    for (int first = 0; first < n; first += 8) {
        if (vs_emitterGroupOutside(u_VsShipEmitters, worldPos, first / 8)) continue;
        for (int i = first; i < min(first + 8, n); i++) {
            vec4 e = texelFetch(u_VsShipEmitters, i * 2);
            vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
            vec3 offset_ship = vs_sosQuatRotateInv(q, worldPos - e.xyz);
            float dist = abs(offset_ship.x) + abs(offset_ship.y) + abs(offset_ship.z);
            float light = max(0.0, e.w - dist);
            maxLight = max(maxLight, light);
        }
#endif
    }
    return maxLight;
}

// VS_NO_SHIP_AO: a program for sides of ships that no other ship is in front of (ShipIndirectDraw).
#ifndef VS_NO_SHIP_AO
// Occluder index of the ship being drawn, whose own AO the mesher already baked.
#ifdef VS_SHIP_INDIRECT
flat in int v_VsSelfShipIndex;
#define u_VsSelfShipIndex v_VsSelfShipIndex
#else
uniform int u_VsSelfShipIndex;
#endif

// Ship AO, both stages: see the include. This is its fragment stage.
#ifdef VS_FLOOD_GRID
// The AO of a vertex goes in the spare component of the ships' light's; see include/vs_ship_shade.glsl.
in vec3 v_VsShadeFlood;
#define VS_SHADE_FLOOD_DECLARED
#define v_VsAoVertex v_VsShadeFlood.z
#endif
#import <valkyrienskies:include/vs_ship_ao.glsl>
#endif
#ifdef VS_FLOOD_GRID
// ===== Flooded ship light ===============================================================================
// Ship light on other ships, straight out of the compute flood (assets/valkyrienskies/shaders/compute), which
// carries the emitters' light through the world's block grid and stops at ship voxels and terrain; and the world
// light ships take away from this face (the deficit planes).
#import <valkyrienskies:include/vs_flood_sections.glsl>
#import <valkyrienskies:include/vs_ship_shade.glsl>
// 0 when the flood could not be produced this frame; then there is no ship light from it at all. 1 when it was but no
// ship gives off any light, 2 when one does.
uniform int u_VsFloodGridValid;

#endif // VS_FLOOD_GRID

#endif // VS_SHIP_ON_SHIP

// (No biome helpers in the FSH — biome lookup happens per-vertex in the VSH and arrives via the
// v_VertexBiomeTint varying. The FSH just multiplies it.)

void main() {
#ifdef VS_NATIVE_PIECE
    vs_clipNativePiece();
#endif
#ifdef VS_SODIUM_09
    vec4 diffuseColor = u_UseRGSS
            ? vs_sampleRGSS(u_BlockTex, v_TexCoord, u_TexelSize)
            : vs_sampleNearest(u_BlockTex, v_TexCoord, u_TexelSize);
#else
    vec4 diffuseColor = texture(u_BlockTex, v_TexCoord, v_MaterialMipBias);
#endif

#ifdef USE_FRAGMENT_DISCARD
#ifdef VS_SODIUM_09
    if (diffuseColor.a < _material_alpha_cutoff(v_Material)) {
#else
    if (diffuseColor.a < v_MaterialAlphaCutoff) {
#endif
        discard;
    }
#endif

#ifdef VS_NATIVE_SHIP_COLOR
#ifdef VS_SODIUM_09
    // 0.9 has the AO in the colour, as vanilla's vertices do.
    diffuseColor *= v_Color;
#else
#ifdef USE_VANILLA_COLOR_FORMAT
    diffuseColor *= v_Color;
#else
    diffuseColor.rgb *= v_Color.rgb * v_Color.a;
#endif
#endif
#else
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_SHADE) || defined(VS_SHIP_ON_SHIP)
    // World-space normal: the VSH packs the per-quad face direction into the alpha byte, decodes it to a
    // shipyard-space normal, and transforms by u_TransformMatrix. v_WorldNormal is `flat`-interpolated
    // so all 4 quad vertices contribute the same value — exact for a flat quad and free of the
    // dFdx/dFdy precision artifacts on small triangles.
    vec3 worldN = v_WorldNormal;
#endif

    // Fullbright / emissive: the mesher mixin reads the quad's own emissive flag and packs the
    // FULLBRIGHT face slot. v_IsFullbright is the decoded flag — no fragment-time heuristic.
    bool isFullbright = v_IsFullbright != 0;
    bool isShade = v_IsShaded != 0;
    // A light-emitting block (v_IsShaded 2): vanilla never gives those AO, so neither does any VS AO term. A face that
    // is not a full cube's (3) has its own AO in the colour already, and takes no projected AO either.
    bool receivesAo = v_IsShaded == 1;

    vec2 lightCoord;
    float aoMultiplier;
#if defined(VS_SHIP_ON_SHIP) && defined(VS_FLOOD_GRID)
    // The sky light ships take away from here, were all of it here, and the light other ships' lamps give.
    vec2 vsShips = u_VsFloodGridValid != 0 ? vsf_shipsLight(v_CameraRelWorldPos, u_VsRenderOrigin, worldN, 15.0) : vec2(0.0);
#endif
#ifdef VS_DYNAMIC_LIGHT
    // Absolute world position of the fragment (camera-relative + integer origin).
    vec3 worldPos = v_CameraRelWorldPos + vec3(u_VsRenderOrigin);
    // Default-init so the compiler can prove the values are defined when we skip the smooth-fetch branch
    // (vs_lightSmooth doesn't write its out param on early-return paths).
    VsLightAo vsLight;
    // World light a ship's hull keeps from this face, as UV: the flood's deficit half a block out of it (see the
    // world FSH). Taken off the world-sampled light only; the ship's own baked torches are its own.
    vec2 vsShipDeficit = vec2(0.0);
#if defined(VS_SHIP_ON_SHIP) && defined(VS_FLOOD_GRID)
    // The ships' own boxes, and the flood where a vertex found something else in the way (include/vs_ship_shade.glsl).
    vec2 vsFlooded = u_VsFloodGridValid != 0 && vsf_asksFlood()
        ? vsf_deficitShip(worldPos, worldN) : vec2(0.0);
    vsShipDeficit.x = vsFlooded.x / 16.0;
    // Once it is known how much sky light there is to take away.
    #define VS_SKY_DEFICIT(sky) if (u_VsFloodGridValid != 0) vsShipDeficit.y = \
        mix(max(((sky) - VS_LIGHT_COORD_OFFSET) * 16.0 + vsShips.x - 15.0, 0.0), vsFlooded.y, v_VsShadeFlood.x) / 16.0;
#else
    #define VS_SKY_DEFICIT(sky)
#endif
    vsLight.light = vec2(0.0);
    vsLight.ao = 1.0;
    if (isFullbright) {
        // Skip the world-light lookup entirely; fullbright = max lightmap, no AO, no directional shade.
        lightCoord = vec2(VS_UV_MAX);
        aoMultiplier = 1.0;
    } else if (vs_lightSmooth(worldPos, worldN, vsLight)) {
        VS_SKY_DEFICIT(vsLight.light.y)
        // World-space lighting + AO at the ship's rendered location.
        // Block-light: max with baked so ship-internal torches still glow (they live in shipyard, the
        //   world engine doesn't see them here).
        // Sky-light: take from world (baked sky is from shipyard, irrelevant to the ship's actual
        //   location).
        // AO: combine world-external AO with the ship-internal AO baked into v_Color.a by the mesher.
        lightCoord = vec2(
            max(max(vsLight.light.x - vsShipDeficit.x, VS_UV_MIN), v_BakedLightCoord.x),
            max(vsLight.light.y - vsShipDeficit.y, VS_UV_MIN)
        );
        aoMultiplier = receivesAo ? vsLight.ao * v_Color.a : 1.0;
    } else {
        // Fallback when the smooth lookup misses (section not tracked yet).
        vec2 flatLight;
        if (vs_lightFlat(worldPos, flatLight)) {
            VS_SKY_DEFICIT(flatLight.y)
            lightCoord = vec2(
                max(max(flatLight.x - vsShipDeficit.x, VS_UV_MIN), v_BakedLightCoord.x),
                max(flatLight.y - vsShipDeficit.y, VS_UV_MIN)
            );
        } else {
            lightCoord = clamp(v_BakedLightCoord, VS_UV_MIN, VS_UV_MAX);
        }
        aoMultiplier = v_Color.a;
    }
#else
    // Dynamic lighting disabled: just use the shipyard-baked lightmap. Caves and torches in the world
    // will not affect the ship; the shipyard's open-sky bake means everything looks brightly lit even
    // underground.
    if (isFullbright) {
        lightCoord = vec2(VS_UV_MAX);
        aoMultiplier = 1.0;
    } else {
        lightCoord = clamp(v_BakedLightCoord, VS_UV_MIN, VS_UV_MAX);
        aoMultiplier = v_Color.a;
    }
#endif

    // BlockColors-baked vertex tint multiplied by the rasterizer-blended world-biome tint sampled
    // per-vertex in the VSH. v_VertexBiomeTint is vec3(1.0) for non-biome quads, so this is a no-op
    // there. For biome-tinted quads the mesher mixin already white-d out v_Color.rgb so the multiply
    // yields just the world-biome color smoothly blended across the quad's vertices.
    vec3 vertTint = v_Color.rgb * v_VertexBiomeTint;

#ifdef VS_SHIP_ON_SHIP
    // Ship-on-ship: the world-from-ship storage holds every ship's voxels projected into world coords
    // (and dilated emitter values). Reading it at this fragment's world block lets nearby ships shadow /
    // illuminate this ship's surface. Skipped for fullbright quads (already at max lightmap) and reuses
    // the same world-position varyings as VS_DYNAMIC_LIGHT.
    float sosShipAo = 1.0;
    float vsDbgSosLight = 0.0;
    if (!isFullbright) {
        // Ship emitters anywhere (own ship + other ships). The emitter list stores world-space FLOAT
        // coords, so as a ship slides sub-block the distance from each fragment varies continuously —
        // the lit area tracks ship motion without any block-grid quantization.
        vec3 sosWorldPos = v_CameraRelWorldPos + vec3(u_VsRenderOrigin);
#ifdef VS_FLOOD_GRID
        // Another ship's lamps on this one: from that ship's own box, and the flood where something is in the way. This ship's
        // own light is baked into it. 2 when some ship gives off light; the flood has none to read otherwise.
        float sosLight = vsShips.y;
        if (u_VsFloodGridValid > 1 && v_VsShadeFlood.y > 0.0) {
            sosLight = mix(sosLight, max(vsf_floodShip(sosWorldPos, worldN), 0.0), v_VsShadeFlood.y);
        }
#else
        // No compute support: fall back to the unoccluded emitter falloff, as this path always was.
        float sosLight = vs_sosEmitterLight(sosWorldPos);
#endif
        vsDbgSosLight = sosLight;
        if (sosLight > 0.0) {
            lightCoord.x = max(lightCoord.x, sosLight / 16.0 + VS_LIGHT_COORD_OFFSET);
        }

        // Ship-to-ship AO from every OTHER ship's voxels. This ship's own AO is already baked into the
        // mesh, so the vertex shader leaves its voxels out.
#ifndef VS_NO_SHIP_AO
        sosShipAo = receivesAo ? vsao_shipAo(sosWorldPos, worldN, u_VsSelfShipIndex) : 1.0;
#endif
    }
#endif

    vec4 lightSample = texture(u_LightTex, lightCoord);
#ifndef VS_SODIUM_09
#if defined(VS_SHIP_ON_SHIP) && defined(VS_SHIP_SHADOW_MAP)
    if (!isFullbright) {
        lightSample = vs_shipShadowLight(u_LightTex, lightCoord,
            v_CameraRelWorldPos + vec3(u_VsRenderOrigin) + worldN * 0.04, worldN);
    }
#endif
#endif
    diffuseColor.rgb *= vertTint * lightSample.rgb;

#ifdef VS_SHIP_ON_SHIP
    // Stack the ship-to-ship AO with the existing aoMultiplier additively (in occlusion-loss space) —
    // same compounding rule the world FSH uses for vanilla x ship AO so two op cells at a corner sum to
    // loss 0.4 instead of 0.64. Floor at 0.2 matches sodium's deepest opaque AO.
    aoMultiplier = max(0.4, aoMultiplier - (1.0 - sosShipAo)); // vanilla's deepest AO, see vsao_shipAo
#endif

#ifdef VS_DYNAMIC_SHADE
    // Directional shade (vanilla "side darkening"): applied only when the quad opted in AND we didn't
    // detect fullbright above. aoMultiplier is already 1.0 for fullbright so the else-branch is a no-op
    // there too. Disabled: just AO-darken; ship sides won't have the vanilla direction-based brightness
    // drop.
    if (isShade && !isFullbright) {
        diffuseColor.rgb *= vanillaShadeFromNormal(worldN) * aoMultiplier;
    } else {
        diffuseColor.rgb *= aoMultiplier;
    }
#else
    // World-space shading off: the VSH folded the face's fixed shade into v_Color.
    diffuseColor.rgb *= aoMultiplier;
#endif
#endif // VS_NATIVE_SHIP_COLOR

#ifdef VS_MATERIAL_TERRAIN
    vs_applyShipMaterial(diffuseColor);
#endif
#ifdef VS_TERRAIN_MASK
    if (vs_MaskMode != 0) {
        fragColor = vec4(vs_MaskMode == 2 ? diffuseColor.a : 1.0);
        return;
    }
#endif

#ifdef VS_SODIUM_09
    fragColor = _linearFog(diffuseColor, v_FragDistance, u_FogColor, u_EnvironmentFog, u_RenderFog, v_FadeFactor);
#else
    fragColor = _linearFog(diffuseColor, v_FragDistance, u_FogColor, u_FogStart, u_FogEnd);
#endif

#ifdef VS_DEBUG_SHIP_LIGHT
    // ===== Ship-chunk light source paint =========================================================
    // Which of the two block-light sources is lighting this ship fragment?
    //
    //   RED   = v_BakedLightCoord.x, the SHIPYARD-baked lightmap, baked at mesh-compile time.
    //   GREEN = the world-sampled light at the ship's rendered position.
    //
    // The shipyard lightmap is not occlusion-aware -- probed on the client it is a plain
    // 15-minus-manhattan falloff, with solid stone reading 13 and 14 -- so if a ship's outer hull shows
    // RED far from an enclosed emitter, its own lamp is shining through solid blocks. That is the thing
    // to confirm before rewiring self-lighting onto the flood.
    //
    // Written OVER the finished fragColor, never as an early return: returning early lets the compiler
    // drop the texture reads above and sodium's bindUniform then throws on the missing sampler. The
    // 1e-4 term keeps them all live.
    {
        float dbgBaked = max(0.0, v_BakedLightCoord.x * 16.0 - 0.5);
#ifdef VS_DYNAMIC_LIGHT
        float dbgWorld = max(0.0, vsLight.light.x * 16.0 - 0.5);
#else
        float dbgWorld = 0.0;
#endif
        // Constant blue marks "this fragment is a ship chunk". Without it an unlit hull paints pure
        // black and is indistinguishable from the night sky behind it, so a shot showing no leak and a
        // shot with the ship out of frame look identical -- which is exactly how the first attempt at
        // this measurement went.
#if VS_DEBUG_SHIP_LIGHT == 4
        // Mode 4 isolates the two ship-on-ship terms so a drag can say which one is unstable:
        // RED = the ship-to-ship LIGHT received, GREEN = the ship-to-ship AO applied to it.
#ifdef VS_SHIP_ON_SHIP
        fragColor = vec4(clamp(vsDbgSosLight / 15.0, 0.0, 1.0),
                         clamp(sosShipAo, 0.0, 1.0),
                         0.20, 1.0) + fragColor * 1.0e-4;
#else
        fragColor = vec4(0.0, 0.0, 0.20, 1.0) + fragColor * 1.0e-4;
#endif
#else
        fragColor = vec4(clamp(dbgBaked / 15.0, 0.0, 1.0),
                         clamp(dbgWorld / 15.0, 0.0, 1.0),
                         0.20, 1.0) + fragColor * 1.0e-4;
#endif
    }
#endif

}
