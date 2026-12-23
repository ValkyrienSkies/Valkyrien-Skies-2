#version 330 core

// VS ship chunk vertex shader.
//
// The mesher packs AO level, face slot and biome resolver into the vertex colour's alpha byte (see
// VsVertexFlagPacker), and this shader decodes them.
//
// One source for every Sodium generation. VsShaderSource settles VS_SODIUM_05 / VS_SODIUM_09 before Sodium's
// parser sees the file (each generation ships different includes, and the parser resolves every #import); within
// 0.5, VS_EMBEDDIUM (below) tells Embeddium on Forge from Sodium on Fabric. What differs is Sodium's interface:
//   * 0.9 moved the matrices, fog and atlas parameters into the u_Globals block (globals.glsl), so
//     chunk_matrices.glsl is gone and u_TexCoordShrink is no longer a standalone uniform;
//   * 0.9's getFragDistance returns both distance metrics at once, and fog takes the pair plus the section fade;
//   * 0.9's chunk_material.glsl lost _material_mip_bias, so the material bits go to the fragment stage whole;
//   * Embeddium decodes its vertices into an integer light coordinate and has no atlas shrink.

#import <sodium:include/fog.glsl>
#ifdef VS_SODIUM_09
#import <sodium:include/globals.glsl>
#endif
#import <sodium:include/chunk_vertex.glsl>
#ifndef VS_SODIUM_09
#import <sodium:include/chunk_matrices.glsl>
#import <sodium:include/chunk_material.glsl>
#endif

#ifdef VS_SODIUM_05
// Embeddium (Forge) and Sodium 0.5 (Fabric) decode chunk vertices differently. Embeddium's chunk_vertex.glsl needs
// its decode constants passed in as defines, so VERT_POS_SCALE is how this tells them apart.
#ifdef VERT_POS_SCALE
#define VS_EMBEDDIUM
#endif
#endif

// u_TransformMatrix: ship-to-world matrix, used to lift the per-quad face normal into world space.
// Needed when shade is on, when the world-light pipeline runs, or when ship-on-ship AO projects
// occluders onto this face. ShipThing.bindUniform must agree with this gate.
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_SHADE) || defined(VS_SHIP_ON_SHIP)
uniform mat4 u_TransformMatrix;
#endif
// u_LocalToCameraRel: maps sodium's chunk-local pos into camera-relative world space. The VSH uses it
// to emit v_CameraRelWorldPos (consumed by the FSH light/AO paths) and to compute the per-vertex
// worldPos for the biome lookup. ShipThing binds the matching uniform only when one of those consumers
// is on.
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_BIOME) || defined(VS_SHIP_ON_SHIP)
uniform mat4 u_LocalToCameraRel;
uniform ivec3 u_VsRenderOrigin;
#endif
#ifdef VS_DYNAMIC_BIOME
uniform usamplerBuffer u_VsBiomeSections;
uniform usamplerBuffer u_VsBiomeLut;
#endif

out vec4 v_Color;
out vec2 v_TexCoord;
out vec2 v_BakedLightCoord;
// Camera-relative WORLD pos; FSH reads it (+ u_VsRenderOrigin) to recover absolute world block coords
// for the world-light lookup.
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
out vec3 v_CameraRelWorldPos;
#endif
// World-space surface normal recovered from the per-quad face slot via u_TransformMatrix. Used by
// world-light per-axis interp, directional shade, and ship-on-ship AO — declared if any of those are on.
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_SHADE) || defined(VS_SHIP_ON_SHIP)
flat out vec3 v_WorldNormal;
#endif
// Decoded VS vertex flags packed by the BlockRenderer mixin into the alpha byte of the vertex colour.
// See VsVertexFlagPacker for the packing contract:
//   alpha bits 0-2: AO level (0..5 mapped to 0/0.2/0.4/0.6/0.8/1.0; 6 AO already in the colour; 7 no AO)
//   alpha bits 3-5: face slot (0 DOWN, 1 UP, 2 N, 3 S, 4 W, 5 E, 6 UNSHADED, 7 FULLBRIGHT)
//   alpha bits 6-7: resolverType (0 none, 1 grass, 2 foliage, 3 water)
flat out int v_ResolverType;
flat out int v_IsShaded;
flat out int v_IsFullbright;
// Rasterizer-blended world-biome RGB sampled at each vertex. vec3(1.0) for non-biome quads so the FSH
// multiply is a no-op.
out vec3 v_VertexBiomeTint;

#ifdef VS_SODIUM_09
// Material bits, forwarded whole. 0.9's chunk_material.glsl no longer exposes a mip bias, and the alpha
// cutoff is cheap enough to unpack at the fragment.
flat out uint v_Material;
#else
out float v_MaterialMipBias;
#ifdef USE_FRAGMENT_DISCARD
out float v_MaterialAlphaCutoff;
#endif
#endif

#ifdef VS_SODIUM_09
out vec2 v_FragDistance;
// Section fade-in, 0 while a freshly built section is still appearing. Fed to _linearFog, which uses it
// to fade the section in from the fog colour.
out float v_FadeFactor;
#else
#ifdef USE_FOG
out float v_FragDistance;
#endif
#endif

#ifndef VS_SODIUM_09
uniform int u_FogShape;
#endif
uniform vec3 u_RegionOffset;
#ifdef VS_SODIUM_09
uniform isamplerBuffer u_SectionTimeInfo;
uniform int u_CurrentTime;
uniform uint u_RegionID;
#else
#ifndef VS_EMBEDDIUM
uniform vec2 u_TexCoordShrink;
#endif
#endif

#import <valkyrienskies:include/chunk_draw.glsl>

#ifdef VS_DYNAMIC_BIOME
// ===== Per-vertex biome color lookup =====================================
// Mirrors the FSH's lookup; layout is fixed by VsShipBiomeColorStorage:
//   3 resolvers * 16x16 colors = 768 R32UI ints (3072 B) per section.
const uint VS_BIOME_CELLS_PER_RESOLVER = 256u;
const uint VS_BIOME_SECTION_SIZE_INTS = 768u;

uint vs_indexBiomeLut(uint i) { return texelFetch(u_VsBiomeLut, int(i)).r; }
uint vs_indexBiome(uint i) { return texelFetch(u_VsBiomeSections, int(i)).r; }

bool vs_nextBiomeLut(uint base, int coord, out uint next) {
    int start = int(vs_indexBiomeLut(base));
    uint size = vs_indexBiomeLut(base + 1u);
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = vs_indexBiomeLut(base + 2u + uint(idx));
    return false;
}

bool vs_chunkCoordToBiomeSectionIndex(ivec3 sectionPos, out uint index) {
    uint first;
    if (vs_nextBiomeLut(0u, sectionPos.y, first) || first == 0u) return true;
    uint second;
    if (vs_nextBiomeLut(first, sectionPos.x, second) || second == 0u) return true;
    uint sectionIndex;
    if (vs_nextBiomeLut(second, sectionPos.z, sectionIndex) || sectionIndex == 0u) return true;
    index = sectionIndex - 1u;
    return false;
}

vec3 vs_unpackRgb8(uint v) {
    return vec3(
        float( v        & 0xFFu),
        float((v >>  8u) & 0xFFu),
        float((v >> 16u) & 0xFFu)
    ) * (1.0 / 255.0);
}

// Bilinear blend of the four block colours around worldPos, sampled half a block back so the taps are
// the blocks whose centres surround it. This is how Sodium tints world blocks per vertex
// (BlendedColorProvider), so a ship lines up with the terrain next to it, and a ship sliding across the
// grid changes tint continuously instead of snapping a whole block whenever a vertex crosses a block
// boundary. Taps in untracked sections are dropped and the rest renormalised; vec3(1.0) when none are
// tracked.
vec3 vs_biomeColorAt(vec3 worldPos, int resolverSlot) {
    vec3 p = worldPos - 0.5;
    ivec3 base = ivec3(floor(p));
    vec2 f = p.xz - vec2(base.xz);
    ivec3 baseSection = base >> 4;
    uint baseIndex;
    bool baseMissing = vs_chunkCoordToBiomeSectionIndex(baseSection, baseIndex);

    vec3 acc = vec3(0.0);
    float weight = 0.0;
    for (int i = 0; i < 4; i++) {
        ivec3 c = base + ivec3(i & 1, 0, i >> 1);
        vec2 w2 = mix(vec2(1.0) - f, f, vec2(float(i & 1), float(i >> 1)));
        float w = w2.x * w2.y;
        if (w <= 0.0) continue;
        // All four taps usually share one section; only re-walk the LUT when one doesn't.
        uint sectionIndex = baseIndex;
        if ((c >> 4) != baseSection) {
            if (vs_chunkCoordToBiomeSectionIndex(c >> 4, sectionIndex)) continue;
        } else if (baseMissing) {
            continue;
        }
        ivec2 cell = c.xz & 15;
        uint addr = sectionIndex * VS_BIOME_SECTION_SIZE_INTS
                  + uint(resolverSlot) * VS_BIOME_CELLS_PER_RESOLVER
                  + uint(cell.x) + uint(cell.y) * 16u;
        acc += w * vs_unpackRgb8(vs_indexBiome(addr));
        weight += w;
    }
    return weight > 0.0 ? acc / weight : vec3(1.0);
}
#endif

// Convert face slot (see packing contract above) to a shipyard-space normal. FACE_UNSHADED returns +Y
// just so the value is finite; the FSH gates on v_IsShaded before using v_WorldNormal.
vec3 vs_faceSlotToNormal(uint slot) {
    if (slot == 0u) return vec3(0.0, -1.0, 0.0);
    if (slot == 1u) return vec3(0.0,  1.0, 0.0);
    if (slot == 2u) return vec3(0.0,  0.0, -1.0);
    if (slot == 3u) return vec3(0.0,  0.0,  1.0);
    if (slot == 4u) return vec3(-1.0, 0.0, 0.0);
    if (slot == 5u) return vec3( 1.0, 0.0, 0.0);
    return vec3(0.0, 1.0, 0.0);
}
// =========================================================================

#ifdef VS_DYNAMIC_LIGHT
// ===== World light window, vertex half ===================================================================
// The ship FSH lights each fragment from the world light storage: vs_lightSmooth reads the 27 blocks around
// the fragment's world cell (light and blocker bits) and blends them trilinearly. It used to fetch those per
// fragment. Now each vertex fetches them once for its whole quad and hands them over flat, and the fragment
// rebuilds exactly the neighbourhood it would have fetched.
//
// That needs the vertex to know which ship block its quad belongs to, which a vertex on a block corner cannot
// tell by itself. The mesher tags it (VsVertexFlagPacker.blockSideBits): the low bit of R, G and B says
// whether each block-local coordinate of the vertex is >= 0.5. Every point of the quad lies in that block's
// unit cube, whose world AABB is at most sqrt(3) wide, so the fragments' cells span at most three blocks per
// axis and their 27-neighbourhoods fit a 5x5x5 window. A quad reaching outside its block, or one the mesher
// did not tag, still gets the exact light: its fragments fall back to fetching.
uniform usamplerBuffer u_VsLightSections;
uniform usamplerBuffer u_VsLightLut;

// Window block k = x + 5y + 25z, counted from the window's min corner in world blocks. Its light byte, as
// stored (block light | sky light << 4), is byte (k & 3) of component ((k >> 2) & 3) of element (k >> 4).
// That leaves the top three bytes of element 7's .w:
//   bits  8-15: bit (sx + 2sy + 4sz) set when the section at offset s in {0,1}^3 from the corner's section
//               is tracked;
//   bits 16-30: the corner's x, y and z mod 32, five bits each. A fragment that can use the window has its
//               cell 1 to 3 blocks above the corner on each axis, which pins down the rest.
// Element 8 has bit k set when window block k is a blocker.
// Packed this tightly because a fully featured ship program is at the edge of the varying budget.
flat out uvec4 v_VsLightWin[9];

// Must match the light storage layout the FSH's lookup reads (VsShipLightStorage).
const uint VSW_SECTION_SIZE_INTS = 1641u;
const uint VSW_LIGHT_START_INTS = 183u;

bool vsw_nextLut(uint base, int coord, out uint next) {
    int start = int(texelFetch(u_VsLightLut, int(base)).r);
    uint size = texelFetch(u_VsLightLut, int(base) + 1).r;
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = texelFetch(u_VsLightLut, int(base + 2u + uint(idx))).r;
    return false;
}

// The section's offset in u_VsLightSections, or false when it is not tracked.
bool vsw_section(ivec3 sectionPos, out uint sectionOffset) {
    uint first;
    if (vsw_nextLut(0u, sectionPos.y, first) || first == 0u) return false;
    uint second;
    if (vsw_nextLut(first, sectionPos.x, second) || second == 0u) return false;
    uint index;
    if (vsw_nextLut(second, sectionPos.z, index) || index == 0u) return false;
    sectionOffset = (index - 1u) * VSW_SECTION_SIZE_INTS;
    return true;
}

// Writes the light window for this vertex's quad. vertexLocal is the vertex in the chunk's integer-aligned
// frame (sodium's position before the camera-relative region offset is added), color its packed vertex
// colour, regionOffset the u_RegionOffset that takes that frame to sodium's `position`.
void vsw_emit(bool fullbright, vec3 vertexLocal, vec4 color, vec3 regionOffset) {
    uvec4 window[9] = uvec4[9](uvec4(0u), uvec4(0u), uvec4(0u), uvec4(0u), uvec4(0u),
                               uvec4(0u), uvec4(0u), uvec4(0u), uvec4(0u));
    if (!fullbright) {
        // The ship block this vertex's quad belongs to: the mesher's side bits move the vertex half a block
        // into it on each axis.
        bvec3 farSide = notEqual(uvec3(color.rgb * 255.0 + 0.5) & 1u, uvec3(0u));
        vec3 shipBlock = floor(vertexLocal + mix(vec3(0.5), vec3(-0.5), farSide));

        // World AABB of that block's unit cube. 1/64 of slack so a fragment that interpolation rounds a hair
        // outside the cube still lands inside; the cube is at most sqrt(3) wide, so the cells still span at
        // most three blocks.
        mat3 linear = mat3(u_LocalToCameraRel);
        vec3 centre = (u_LocalToCameraRel * vec4(shipBlock + regionOffset + 0.5, 1.0)).xyz
            + vec3(u_VsRenderOrigin);
        vec3 halfExtent = 0.5 * (abs(linear[0]) + abs(linear[1]) + abs(linear[2]));
        ivec3 origin = ivec3(floor(centre - halfExtent - 1.0 / 64.0)) - 1;

        // The sections the window touches, at most two per axis.
        ivec3 firstSection = origin >> 4;
        ivec3 lastSection = (origin + 4) >> 4;
        uint sectionOffsets[8];
        int tracked = 0;
        for (int i = 0; i < 8; i++) {
            sectionOffsets[i] = 0u;
            ivec3 section = firstSection + ivec3(i & 1, (i >> 1) & 1, i >> 2);
            if (any(greaterThan(section, lastSection))) continue;
            if (vsw_section(section, sectionOffsets[i])) tracked |= 1 << i;
        }

        // Each block comes from its own section when that is tracked, otherwise from a tracked neighbour's
        // 1-block border. A fragment reads its 27 blocks from its own cell's section, border included, so
        // every block a fragment in a tracked section can need is found one way or the other.
        uint cachedLightIndex = 0xFFFFFFFFu;
        uint cachedLight = 0u;
        uint cachedSolidIndex = 0xFFFFFFFFu;
        uint cachedSolid = 0u;
        for (int z = 0; z < 5; z++) {
            for (int y = 0; y < 5; y++) {
                for (int x = 0; x < 5; x++) {
                    ivec3 c = origin + ivec3(x, y, z);
                    ivec3 own = (c >> 4) - firstSection;
                    int from = own.x + 2 * own.y + 4 * own.z;
                    if ((tracked & (1 << from)) == 0) {
                        from = -1;
                        for (int i = 0; i < 8; i++) {
                            ivec3 section = firstSection + ivec3(i & 1, (i >> 1) & 1, i >> 2);
                            if ((tracked & (1 << i)) != 0 && all(greaterThanEqual(c, section * 16 - 1))
                                    && all(lessThanEqual(c, section * 16 + 16))) {
                                from = i;
                                break;
                            }
                        }
                        if (from < 0) continue;
                    }
                    ivec3 section = firstSection + ivec3(from & 1, (from >> 1) & 1, from >> 2);
                    ivec3 inSection = c - section * 16 + 1;
                    uint offset = uint(inSection.x) + uint(inSection.z) * 18u + uint(inSection.y) * 324u;

                    // Neighbouring blocks share words, so keep the last one of each.
                    uint lightIndex = sectionOffsets[from] + VSW_LIGHT_START_INTS + (offset >> 2u);
                    if (lightIndex != cachedLightIndex) {
                        cachedLight = texelFetch(u_VsLightSections, int(lightIndex)).r;
                        cachedLightIndex = lightIndex;
                    }
                    uint solidIndex = sectionOffsets[from] + (offset >> 5u);
                    if (solidIndex != cachedSolidIndex) {
                        cachedSolid = texelFetch(u_VsLightSections, int(solidIndex)).r;
                        cachedSolidIndex = solidIndex;
                    }

                    int k = x + 5 * y + 25 * z;
                    window[k >> 4][(k >> 2) & 3] |= ((cachedLight >> ((offset & 3u) << 3u)) & 0xFFu) << uint((k & 3) * 8);
                    if ((cachedSolid & (1u << (offset & 31u))) != 0u) {
                        window[8][k >> 5] |= 1u << uint(k & 31);
                    }
                }
            }
        }
        uvec3 originLow = uvec3(origin & 31);
        window[7].w |= (uint(tracked) << 8u) | (originLow.x << 16u) | (originLow.y << 21u) | (originLow.z << 26u);
    }
    v_VsLightWin[0] = window[0];
    v_VsLightWin[1] = window[1];
    v_VsLightWin[2] = window[2];
    v_VsLightWin[3] = window[3];
    v_VsLightWin[4] = window[4];
    v_VsLightWin[5] = window[5];
    v_VsLightWin[6] = window[6];
    v_VsLightWin[7] = window[7];
    v_VsLightWin[8] = window[8];
}
// ===== end world light window, vertex half ===============================================================
#endif

#ifdef VS_SHIP_ON_SHIP
// Per-frame index of the ship being drawn, matched against each occluder's .w so a ship never
// applies its own AO on top of what the mesher already baked. -1 while drawing anything else.
uniform int u_VsSelfShipIndex;

// Ship AO, both stages: see the include. This is its vertex stage.
#define VS_AO_VERTEX
#import <valkyrienskies:include/vs_ship_ao.glsl>
#endif

void main() {
    _vert_init();

    vec3 translation = u_RegionOffset + _get_draw_translation(_draw_id);
    vec3 position = _vert_position + translation;

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
    // Camera-relative world position; + u_VsRenderOrigin is the absolute world position, which the world
    // light and ship-on-ship lookups take per fragment.
    v_CameraRelWorldPos = (u_LocalToCameraRel * vec4(position, 1.0)).xyz;
#endif

#ifdef VS_SODIUM_09
    v_FragDistance = getFragDistance(position);

    // Section fade-in. Computed unconditionally: u_SectionTimeInfo, u_CurrentTime and u_RegionID are
    // bound as required uniforms by DefaultShaderInterface, and GLSL would strip any of them that no
    // live code path reads, which makes the bind throw at link time.
    int chunkFade = texelFetch(u_SectionTimeInfo, int((u_RegionID * 256u) + _draw_id)).r;
    float fade = clamp(float(u_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0, 1.0);
    v_FadeFactor = (chunkFade < 0) ? 1.0 : fade;
#else
#ifdef USE_FOG
    v_FragDistance = getFragDistance(u_FogShape, position);
#endif
#endif

    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);

#ifdef VS_EMBEDDIUM
    // Embeddium's _vert_tex_light_coord is ivec2 holding light_value*16 bytes
    // (range [0, 240]); the fragment shader expects the [0, 1] UV form.
    v_BakedLightCoord = vec2(_vert_tex_light_coord) / 256.0;
#else
    v_BakedLightCoord = _vert_tex_light_coord;
#endif
    // Decode the alpha layout: ao(3) | face(3) | resolver(2). AO uses a custom mapping where the integer
    // level maps to ao = level * 0.2, which exactly captures sodium's discrete AO values
    // {0, 0.2, 0.4, 0.6, 0.8, 1.0}.
    uint aoByte = uint(_vert_color.a * 255.0 + 0.5);
    uint aoLevel = aoByte & 7u;
    uint faceSlot = (aoByte >> 3u) & 7u;
    v_ResolverType = int((aoByte >> 6u) & 3u);
    // faceSlot 0-5 = shaded cardinal, 6 = unshaded (fluids etc.), 7 = fullbright (emissive)
    // AO level 7: a light-emitting block, which vanilla shades but never gives AO (VsVertexFlagPacker). 2 tells
    // the FSH to keep the face shade and skip ship AO and world AO.
    // AO level 6: a face that is not a full cube's (a pipe, a stair), whose own AO is already in the colour
    // (VsVertexFlagPacker.AO_LEVEL_IN_COLOR). 3 tells the FSH to shade it by its face and add no projected AO.
    v_IsShaded = (faceSlot < 6u) ? (aoLevel == 7u ? 2 : (aoLevel == 6u ? 3 : 1)) : 0;
    v_IsFullbright = (faceSlot == 7u) ? 1 : 0;
    float aoFloat = aoLevel >= 6u ? 1.0 : float(aoLevel) * 0.2;
#ifdef VS_DYNAMIC_SHADE
    v_Color = vec4(_vert_color.rgb, aoFloat);
#else
    // World-space shading off: the face keeps the shade vanilla gives it for the way it points in the ship, as Sodium
    // would have baked it (VsVertexFlagPacker.standardShade). The mesher divided that out of the colour to pack the
    // AO, and leaving it out made every face of a ship equally bright. Folded into the colour, which the FSH only
    // multiplies by, rather than sent as a varying of its own: the busiest ship programs have no location to spare.
    // Unshaded (6) and fullbright (7) slots keep 1.0.
    float fixedShade = faceSlot == 0u ? 0.5 : faceSlot == 1u ? 1.0 : faceSlot <= 3u ? 0.8 : faceSlot <= 5u ? 0.6 : 1.0;
    v_Color = vec4(_vert_color.rgb * fixedShade, aoFloat);
#endif

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_DYNAMIC_SHADE) || defined(VS_SHIP_ON_SHIP)
    // World-space surface normal: shipyard-space face direction transformed by the ship-to-world matrix.
    // All four vertices of a quad share the same face slot, so flat-interpolating this is exact.
    vec3 shipyardNormal = vs_faceSlotToNormal(faceSlot);
    v_WorldNormal = normalize((u_TransformMatrix * vec4(shipyardNormal, 0.0)).xyz);
#endif
#ifdef VS_SHIP_ON_SHIP
    vsao_emit(faceSlot < 6u && aoLevel < 6u, v_CameraRelWorldPos + vec3(u_VsRenderOrigin), v_WorldNormal,
              u_VsSelfShipIndex);
#endif
#ifdef VS_DYNAMIC_LIGHT
    vsw_emit(faceSlot == 7u, _vert_position + _get_draw_translation(_draw_id), _vert_color, u_RegionOffset);
#endif

#ifdef VS_DYNAMIC_BIOME
    // Per-vertex biome lookup at the absolute world position. Linear-blended across the quad by the
    // rasterizer for smooth biome transitions; vec3(1.0) when the quad isn't biome-tinted so the FSH
    // multiply is a no-op.
    vec3 worldPosVertex = (u_LocalToCameraRel * vec4(position, 1.0)).xyz + vec3(u_VsRenderOrigin);
    v_VertexBiomeTint = (v_ResolverType > 0)
            ? vs_biomeColorAt(worldPosVertex, v_ResolverType - 1)
            : vec3(1.0);
#else
    v_VertexBiomeTint = vec3(1.0);
#endif

#ifdef VS_EMBEDDIUM
    v_TexCoord = _vert_tex_diffuse_coord;
#else
    v_TexCoord = (_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord;
#endif

#ifdef VS_SODIUM_09
    v_Material = _material_params;
#else
    v_MaterialMipBias = _material_mip_bias(_material_params);
#ifdef USE_FRAGMENT_DISCARD
    v_MaterialAlphaCutoff = _material_alpha_cutoff(_material_params);
#endif
#endif
}
