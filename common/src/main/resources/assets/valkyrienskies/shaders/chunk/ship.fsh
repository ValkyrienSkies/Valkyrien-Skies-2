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
#ifdef VS_SHIP_ON_SHIP
#ifndef VS_SODIUM_09
// Use the shared shadow boxes when ships affect world lighting.
// The shadow map stands in where the flood does not carry sky light; a program without it builds in a tenth of the time.
#ifdef VS_SHIP_SHADOW_MAP
#import <valkyrienskies:include/ship_shadows.glsl>
#endif
#endif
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


#ifdef VS_SHIP_ON_SHIP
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
// Ships' shadow and lamps: the fragment half. See the include.
#import <valkyrienskies:include/vs_flood_sections.glsl>
#import <valkyrienskies:include/vs_ship_shade.glsl>
#endif // VS_FLOOD_GRID
#endif // VS_SHIP_ON_SHIP

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
#define VS_LIGHT_SHIP
#import <valkyrienskies:include/ship_light.glsl>
#endif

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
    // The baked colour's AO is the ship's own.
    float aoMultiplier = v_Color.a;
    float sosShipAo = 1.0;
    float vsWorldBlock = 0.0;
    float vsShipsBlock = 0.0;
    if (isFullbright) {
        // Fullbright = max lightmap, no AO, no directional shade.
        lightCoord = vec2(VS_UV_MAX);
        aoMultiplier = 1.0;
    } else {
        lightCoord = v_BakedLightCoord;
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_ON_SHIP)
        float worldAo;
        vec2 ships = vec2(0.0);
#ifdef VS_SHIP_ON_SHIP
        ships = vs_lightOfShips(15.0, v_CameraRelWorldPos, u_VsRenderOrigin, worldN);
#endif
        lightCoord = vs_shipLight((v_BakedLightCoord - VS_LIGHT_COORD_OFFSET) * 16.0, ships, v_CameraRelWorldPos, u_VsRenderOrigin,
            worldN, true, worldAo, vsWorldBlock, vsShipsBlock) / 16.0 + VS_LIGHT_COORD_OFFSET;
        if (worldAo >= 0.0) aoMultiplier = receivesAo ? worldAo * v_Color.a : 1.0;
#endif
        lightCoord = clamp(lightCoord, VS_UV_MIN, VS_UV_MAX);
#if defined(VS_SHIP_ON_SHIP) && !defined(VS_NO_SHIP_AO)
        // Ship-to-ship AO from every OTHER ship's voxels. This ship's own AO is already baked into the
        // mesh, so the vertex shader leaves its voxels out.
        if (receivesAo) sosShipAo = vsao_shipAo(v_CameraRelWorldPos + vec3(u_VsRenderOrigin), worldN, u_VsSelfShipIndex);
#endif
    }

    // BlockColors-baked vertex tint multiplied by the rasterizer-blended world-biome tint sampled
    // per-vertex in the VSH. v_VertexBiomeTint is vec3(1.0) for non-biome quads, so this is a no-op
    // there. For biome-tinted quads the mesher mixin already white-d out v_Color.rgb so the multiply
    // yields just the world-biome color smoothly blended across the quad's vertices.
    vec3 vertTint = v_Color.rgb * v_VertexBiomeTint;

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
        float dbgBaked = max(0.0, (v_BakedLightCoord.x - VS_LIGHT_COORD_OFFSET) * 16.0);
        float dbgWorld = vsWorldBlock;
        // Constant blue marks "this fragment is a ship chunk". Without it an unlit hull paints pure
        // black and is indistinguishable from the night sky behind it, so a shot showing no leak and a
        // shot with the ship out of frame look identical -- which is exactly how the first attempt at
        // this measurement went.
#if VS_DEBUG_SHIP_LIGHT == 4
        // Mode 4 isolates the two ship-on-ship terms so a drag can say which one is unstable:
        // RED = the ship-to-ship LIGHT received, GREEN = the ship-to-ship AO applied to it.
#ifdef VS_SHIP_ON_SHIP
        fragColor = vec4(clamp(vsShipsBlock / 15.0, 0.0, 1.0),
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
