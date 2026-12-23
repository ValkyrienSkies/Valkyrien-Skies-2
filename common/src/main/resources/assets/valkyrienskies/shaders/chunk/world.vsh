#version 330 core

// VS world chunk vertex shader.
//
// Swapped in for sodium's own chunk shader on non-ship chunks whenever dynamicShipToWorldLighting is on, so ships
// above the world can shadow and illuminate the blocks beneath them.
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

uniform vec3 u_RegionOffset;
#ifdef VS_SODIUM_09
uniform isamplerBuffer u_SectionTimeInfo;
uniform int u_CurrentTime;
uniform uint u_RegionID;
#else
uniform int u_FogShape;
#ifndef VS_EMBEDDIUM
// Sodium 0.5 on Fabric binds u_TexCoordShrink at link time whatever the shader (it shrinks atlas coordinates by
// half a texel against bleeding), so it must be declared and used here. Embeddium has no such uniform.
uniform vec2 u_TexCoordShrink;
#endif
#endif

// Fractional part of the camera's world position (each component in [0, 1)). Sodium's vertex `position`
// is camera-relative using the EXACT camera, so we shift it back by frac(camera) to get
// vertex - floor(camera). Without this, floor() at the fragment shifts by +/-1 as the camera drifts
// through integer block boundaries — producing visible "jumping" of the occlusion.
uniform vec3 u_VsCameraFrac;
// Integer camera origin; v_CameraRelWorldPos + u_VsRenderOrigin is the absolute world position.
uniform ivec3 u_VsRenderOrigin;

out vec4 v_Color;
out vec2 v_TexCoord;
out vec2 v_LightCoord;
// Camera-relative world position. FSH does
// `worldBlock = ivec3(floor(v_CameraRelWorldPos)) + u_VsRenderOrigin`.
out vec3 v_CameraRelWorldPos;
// World-space face normal decoded from the alpha-byte face slot. Flat-interpolated since all 4 vertices
// of a quad share the same face.
flat out vec3 v_WorldNormal;
// 1 when the source quad opted into directional shade and AO; 0 for fluids (slot 6, FACE_UNSHADED) and
// emissive/fullbright quads (slot 7).
flat out int v_IsShaded;

#ifdef VS_SODIUM_09
flat out uint v_Material;
#else
out float v_MaterialMipBias;
#ifdef USE_FRAGMENT_DISCARD
out float v_MaterialAlphaCutoff;
#endif
#endif

#ifdef VS_SODIUM_09
out vec2 v_FragDistance;
out float v_FadeFactor;
#else
#ifdef USE_FOG
out float v_FragDistance;
#endif
#endif

#import <valkyrienskies:include/chunk_draw.glsl>

// Map the 3-bit face slot (see VsVertexFlagPacker) to its world-space surface normal. World blocks are
// axis-aligned, so the slot direction IS the world-space normal — no transform needed (unlike ship
// blocks, which need u_TransformMatrix to lift the shipyard normal into world). Slot 6 (UNSHADED) and 7
// (FULLBRIGHT) get an "up" placeholder; the FSH won't sample for AO on these faces because v_IsShaded
// gates it off.
vec3 vs_faceSlotToWorldNormal(uint slot) {
    if (slot == 0u) return vec3(0.0, -1.0, 0.0);
    if (slot == 1u) return vec3(0.0,  1.0, 0.0);
    if (slot == 2u) return vec3(0.0,  0.0, -1.0);
    if (slot == 3u) return vec3(0.0,  0.0,  1.0);
    if (slot == 4u) return vec3(-1.0, 0.0, 0.0);
    if (slot == 5u) return vec3( 1.0, 0.0, 0.0);
    return vec3(0.0, 1.0, 0.0);
}

// Ship AO, both stages: see the include. This is its vertex stage.
#define VS_AO_VERTEX
#import <valkyrienskies:include/vs_ship_ao.glsl>

#ifdef VS_FLOOD_GRID
// ===== Flooded ship light, vertex half ===================================================================
// The compute passes under assets/valkyrienskies/shaders/compute flood ship light through the world's block
// grid, stopping at ship voxels and terrain, into a section buffer of light bytes (16ths of a level) plus a
// blocker bitmap. The fragment shader samples that trilinearly. It used to fetch its eight taps itself; now
// the provoking vertex fetches a 4x4x4 window of them and hands it over flat. A world quad never leaves its
// block, so every point of a triangle is within one block of the provoking vertex on each axis, and every
// tap any of its fragments can use lies in floor(vertex - 1.5) + [0, 3]. The fragment then rebuilds exactly
// the sample it used to fetch.
uniform usamplerBuffer u_VsWorldFromShipSections;
uniform usamplerBuffer u_VsWorldFromShipLut;

// Must match VsWorldFromShipLightStorage's packed layout.
const uint VSF_SECTION_SIZE_INTS = 5286u; // solid bits, ship light, world light deficit (VsWorldFromShipLightStorage)
const uint VSF_DEFICIT_START_INTS = 1641u;
const uint VSF_SKY_DEFICIT_START_INTS = 3099u;
const uint VSF_LIGHT_START_INTS = 183u;

// Light byte of window tap k = x + 4y + 16z, counted from v_VsFloodOrigin: byte (k & 3) of component
// ((k >> 2) & 3) of element (k >> 4).
flat out uvec4 v_VsFloodLight[4];
// .xy: bit k set when tap k is dropped, because it is a blocker or its section is untracked.
// .z:  bit (sx + 2sy + 4sz) set when the window's section at offset s in {0,1}^3 from v_VsFloodOrigin >> 4
//      is tracked.
flat out uvec4 v_VsFloodMeta;
// The window's min corner, in absolute world block coordinates.
flat out ivec3 v_VsFloodOrigin;

bool vsf_nextLut(uint base, int coord, out uint next) {
    int start = int(texelFetch(u_VsWorldFromShipLut, int(base)).r);
    uint size = texelFetch(u_VsWorldFromShipLut, int(base) + 1).r;
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = texelFetch(u_VsWorldFromShipLut, int(base + 2u + uint(idx))).r;
    return false;
}

bool vsf_section(ivec3 sectionPos, out uint sectionOffset) {
    uint first;
    if (vsf_nextLut(0u, sectionPos.y, first) || first == 0u) return false;
    uint second;
    if (vsf_nextLut(first, sectionPos.x, second) || second == 0u) return false;
    uint index;
    if (vsf_nextLut(second, sectionPos.z, index) || index == 0u) return false;
    sectionOffset = (index - 1u) * VSF_SECTION_SIZE_INTS;
    return true;
}

/** True when the packed blocker bitmap marks this voxel opaque (a ship voxel or world terrain). */
bool vsf_solidAt(uint sectionOffset, ivec3 blockInSection) {
    uint bitOffset = uint(blockInSection.x)
        + uint(blockInSection.z) * 18u
        + uint(blockInSection.y) * 324u;
    uint word = texelFetch(u_VsWorldFromShipSections, int(sectionOffset + (bitOffset >> 5u))).r;
    return (word & (1u << (bitOffset & 31u))) != 0u;
}

// The whole byte, in 16ths of a level. A 4-bit read here was the grid lock: the field could only take 16
// values, so its contours snapped to cell boundaries and the lit pattern jumped a block at a time as a ship
// drifted.
uint vsf_lightByteAt(uint sectionOffset, ivec3 blockInSection) {
    uint byteOffset = uint(blockInSection.x)
        + uint(blockInSection.z) * 18u
        + uint(blockInSection.y) * 324u;
    uint raw = texelFetch(u_VsWorldFromShipSections,
        int(sectionOffset + VSF_LIGHT_START_INTS + (byteOffset >> 2u))).r;
    return (raw >> ((byteOffset & 3u) << 3u)) & 0xFFu;
}

// The world block light (plane VSF_DEFICIT_START_INTS) or sky light (VSF_SKY_DEFICIT_START_INTS) ships take away
// there, in 16ths of a level (VsWorldFromShipLightStorage).
uint vsf_deficitByteAt(uint sectionOffset, ivec3 blockInSection, uint plane) {
    uint byteOffset = uint(blockInSection.x)
        + uint(blockInSection.z) * 18u
        + uint(blockInSection.y) * 324u;
    uint raw = texelFetch(u_VsWorldFromShipSections,
        int(sectionOffset + plane + (byteOffset >> 2u))).r;
    return (raw >> ((byteOffset & 3u) << 3u)) & 0xFFu;
}

// Writes the flood window for this vertex. worldPos is absolute.
void vsf_emit(vec3 worldPos) {
    ivec3 origin = ivec3(floor(worldPos - 1.5));
    ivec3 firstSection = origin >> 4;
    ivec3 lastSection = (origin + 3) >> 4;
    uvec4 light[4] = uvec4[4](uvec4(0u), uvec4(0u), uvec4(0u), uvec4(0u));
    uint anyDeficit = 0u;
    uvec2 dropped = uvec2(0xFFFFFFFFu);
    uint tracked = 0u;

    // At most two sections per axis, and usually one.
    for (int sz = firstSection.z; sz <= lastSection.z; sz++) {
        for (int sy = firstSection.y; sy <= lastSection.y; sy++) {
            for (int sx = firstSection.x; sx <= lastSection.x; sx++) {
                ivec3 section = ivec3(sx, sy, sz);
                uint sectionOffset;
                if (!vsf_section(section, sectionOffset)) continue;
                ivec3 s = section - firstSection;
                tracked |= 1u << uint(s.x + 2 * s.y + 4 * s.z);

                ivec3 lo = max(origin, section * 16);
                ivec3 hi = min(origin + 3, section * 16 + 15);
                for (int z = lo.z; z <= hi.z; z++) {
                    for (int y = lo.y; y <= hi.y; y++) {
                        for (int x = lo.x; x <= hi.x; x++) {
                            ivec3 inSection = (ivec3(x, y, z) & 15) + 1;
                            if (vsf_solidAt(sectionOffset, inSection)) continue;
                            int k = (x - origin.x) + 4 * (y - origin.y) + 16 * (z - origin.z);
                            dropped[k >> 5] &= ~(1u << uint(k & 31));
                            light[k >> 4][(k >> 2) & 3] |= vsf_lightByteAt(sectionOffset, inSection) << uint((k & 3) * 8);
                            anyDeficit |= vsf_deficitByteAt(sectionOffset, inSection, VSF_DEFICIT_START_INTS)
                                | vsf_deficitByteAt(sectionOffset, inSection, VSF_SKY_DEFICIT_START_INTS);
                        }
                    }
                }
            }
        }
    }

    v_VsFloodLight[0] = light[0];
    v_VsFloodLight[1] = light[1];
    v_VsFloodLight[2] = light[2];
    v_VsFloodLight[3] = light[3];
    // .w: whether any of the window's taps has world or sky light a ship takes away. The fragment half samples the
    // deficit plane itself only then -- passing its window too did not fit in the varyings.
    v_VsFloodMeta = uvec4(dropped, tracked, anyDeficit != 0u ? 1u : 0u);
    v_VsFloodOrigin = origin;
}
// ===== end flooded ship light, vertex half ===============================================================
#endif

void main() {
    _vert_init();

    vec3 translation = u_RegionOffset + _get_draw_translation(_draw_id);
    vec3 position = _vert_position + translation;

#ifdef VS_SODIUM_09
    v_FragDistance = getFragDistance(position);

    // See the ship VSH: computed unconditionally so the three uniforms behind it stay live and
    // DefaultShaderInterface's required binds resolve.
    int chunkFade = texelFetch(u_SectionTimeInfo, int((u_RegionID * 256u) + _draw_id)).r;
    float fade = clamp(float(u_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0, 1.0);
    v_FadeFactor = (chunkFade < 0) ? 1.0 : fade;
#else
#ifdef USE_FOG
    v_FragDistance = getFragDistance(u_FogShape, position);
#endif
#endif

    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);

    // Sodium's `position` here is camera-relative using the EXACT camera position. Add the fractional
    // part of the camera back in so the value we pass downstream is `vertex - floor(camera)` — that way
    // the FSH's `floor(v_CameraRelWorldPos) + u_VsRenderOrigin` = floor(vertex) exactly, independent of
    // where the camera sits within its current integer block.
    v_CameraRelWorldPos = position + u_VsCameraFrac;

    // Decode the alpha-byte flag layout (see VsVertexFlagPacker):
    //   bits 0-2: AO level (0..5) -> AO = level * 0.2
    //   bits 3-5: face slot (0=DOWN..5=EAST, 6=UNSHADED, 7=FULLBRIGHT)
    //   bits 6-7: resolverType — unused for world blocks (always 0)
    uint aoByte = uint(_vert_color.a * 255.0 + 0.5);
    uint aoLevel = aoByte & 7u;
    uint faceSlot = (aoByte >> 3u) & 7u;
    // v_Color.a carries pure vanilla AO (no shade). The FSH combines it additively with ship-AO loss and
    // applies face shade after.
    float aoFloat = aoLevel >= 6u ? 1.0 : float(aoLevel) * 0.2;
    v_Color = vec4(_vert_color.rgb, aoFloat);
    v_WorldNormal = vs_faceSlotToWorldNormal(faceSlot);
    // AO level 7: a light-emitting block, which vanilla shades but never gives AO (VsVertexFlagPacker). 2 tells
    // the FSH to keep the face shade and skip ship AO and world AO.
    // AO level 6: a face that is not a full cube's (a stair, a slab), whose own AO is already in the colour
    // (VsVertexFlagPacker.AO_LEVEL_IN_COLOR). 3: shaded by its face, no ship AO.
    v_IsShaded = (faceSlot < 6u) ? (aoLevel == 7u ? 2 : (aoLevel == 6u ? 3 : 1)) : 0;
    vsao_emit(faceSlot < 6u && aoLevel < 6u, v_CameraRelWorldPos + vec3(u_VsRenderOrigin), v_WorldNormal, -1);
#ifdef VS_FLOOD_GRID
    vsf_emit(v_CameraRelWorldPos + vec3(u_VsRenderOrigin));
#endif

    // _vert_tex_light_coord is already normalised to [0, 1] by chunk_vertex.glsl; we sample u_LightTex
    // per-fragment in the FSH rather than here, so it goes across as-is.
#ifdef VS_EMBEDDIUM
    // Embeddium's _vert_tex_light_coord is an ivec2 of raw bytes in [0, 255]; the fragment shader samples
    // u_LightTex itself, so it takes the [0, 1] form Sodium 0.5 already hands over.
    v_LightCoord = vec2(_vert_tex_light_coord) / 256.0;
#else
    v_LightCoord = _vert_tex_light_coord;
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
