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
// Ships' shadow and lamps: the vertex half. See the include.
#import <valkyrienskies:include/vs_flood_sections.glsl>
#import <valkyrienskies:include/light_coord.glsl>
#define VS_SHADE_VERTEX
#define VSF_DEFICIT_AT vsf_deficitVanilla
#import <valkyrienskies:include/vs_ship_shade.glsl>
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

    // _vert_tex_light_coord is already normalised to [0, 1] by chunk_vertex.glsl; we sample u_LightTex
    // per-fragment in the FSH rather than here, so it goes across as-is.
#ifdef VS_EMBEDDIUM
    // Embeddium's _vert_tex_light_coord is an ivec2 of raw bytes in [0, 255]; the fragment shader samples
    // u_LightTex itself, so it takes the [0, 1] form Sodium 0.5 already hands over.
    v_LightCoord = vec2(_vert_tex_light_coord) / 256.0;
#else
    v_LightCoord = _vert_tex_light_coord;
#endif
#ifdef VS_FLOOD_GRID
    vsf_emitShade(v_CameraRelWorldPos, u_VsRenderOrigin, v_WorldNormal, (v_LightCoord.y - VS_LIGHT_COORD_OFFSET) * 16.0, -1);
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
