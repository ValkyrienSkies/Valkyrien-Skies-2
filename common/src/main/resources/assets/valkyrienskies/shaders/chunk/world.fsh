#version 330 core

// VS world chunk fragment shader, a modified copy of sodium's stock chunk FSH. The only effects added on top of
// vanilla world rendering are "ship lights brighten the world" and ship-cast AO: each ship-emitter is fed in as an
// entry in u_VsShipEmitters (vec4 = worldPos + lightLevel) and we max-merge the distance-attenuated contribution
// into the world's lightmap UV; each solid ship voxel is fed in through u_VsShipOccluders and casts a Manhattan
// tent on the surface below it.
//
// Sub-block precision: emitter and occluder world coords are stored as floats, so as a ship moves
// smoothly the lit and shadowed areas on the ground track it continuously.
//
// One source for every Sodium generation; see the world vertex shader for what differs.

#ifndef VS_SODIUM_09
// The shadow map stands in where the flood does not carry sky light; a program without it builds in a tenth of the time.
#ifdef VS_SHIP_SHADOW_MAP
#import <valkyrienskies:include/ship_shadows.glsl>
#endif
#endif
#import <sodium:include/fog.glsl>
#import <valkyrienskies:include/light_coord.glsl>
#ifdef VS_SODIUM_09
#import <sodium:include/globals.glsl>
#import <sodium:include/chunk_material.glsl>
#endif

in vec4 v_Color;            // RGB = chunk-mesher tinted color, .a = pure vanilla AO (no shade)
in vec2 v_TexCoord;
in vec2 v_LightCoord;       // _vert_tex_light_coord (vanilla world lightmap UV)
in vec3 v_CameraRelWorldPos;// world pos relative to camera; + u_VsRenderOrigin = absolute
// Decoded face data from the VSH (see VsVertexFlagPacker). Flat interpolated, since face slot is shared
// by all 4 vertices of a quad.
flat in vec3 v_WorldNormal; // exact world-space face normal, axis-aligned +/-X/+/-Y/+/-Z
flat in int v_IsShaded;     // 0 for fluids and emissive/fullbright quads
#ifdef VS_SODIUM_09
flat in uint v_Material;
in vec2 v_FragDistance;
in float v_FadeFactor;
#else
in float v_FragDistance;
in float v_MaterialMipBias;
in float v_MaterialAlphaCutoff;
#endif

uniform sampler2D u_BlockTex;
uniform sampler2D u_LightTex;
#ifndef VS_SODIUM_09
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
#endif

uniform ivec3 u_VsRenderOrigin;

out vec4 fragColor;

const float WS_UV_MIN = 1.0 / 32.0;
const float WS_UV_MAX = 31.0 / 32.0;

#ifdef VS_SODIUM_09
// ===== Atlas sampling ========================================================
// Copied from Sodium 0.9's own chunk FSH so world blocks drawn through this shader filter exactly like
// the ones drawn through sodium's.

vec4 ws_sampleNearest(sampler2D sampler, vec2 uv, vec2 pixelSize, vec2 du, vec2 dv, vec2 texelScreenSize) {
    vec2 uvTexelCoords = uv / pixelSize;
    vec2 texelCenter = round(uvTexelCoords) - 0.5f;
    vec2 texelOffset = uvTexelCoords - texelCenter;

    texelOffset = (texelOffset - 0.5f) * pixelSize / texelScreenSize + 0.5f;
    texelOffset = clamp(texelOffset, 0.0f, 1.0f);

    uv = (texelCenter + texelOffset) * pixelSize;
    return textureGrad(sampler, uv, du, dv);
}

vec4 ws_sampleNearest(sampler2D source, vec2 uv, vec2 pixelSize) {
    vec2 du = dFdx(uv);
    vec2 dv = dFdy(uv);
    vec2 texelScreenSize = sqrt(du * du + dv * dv);
    return ws_sampleNearest(source, uv, pixelSize, du, dv, texelScreenSize);
}

vec4 ws_sampleRGSS(sampler2D source, vec2 uv, vec2 pixelSize) {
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

    vec4 nearestColor = ws_sampleNearest(source, uv, pixelSize, du, dv, texelScreenSize);

    return mix(nearestColor, rgssColor, blendFactor);
}

#endif
// Ship AO, both stages: see the include. This is its fragment stage.
#import <valkyrienskies:include/vs_ship_ao.glsl>

// Ships' shadow and lamps on world terrain: the fragment half. See the includes.
#ifdef VS_FLOOD_GRID
#import <valkyrienskies:include/vs_flood_sections.glsl>
#import <valkyrienskies:include/vs_ship_shade.glsl>
#endif
#define VS_LIGHT_TERRAIN
#import <valkyrienskies:include/ship_light.glsl>

void main() {
#ifdef VS_SODIUM_09
    vec4 diffuseColor = u_UseRGSS
            ? ws_sampleRGSS(u_BlockTex, v_TexCoord, u_TexelSize)
            : ws_sampleNearest(u_BlockTex, v_TexCoord, u_TexelSize);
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

    float shipLight;
    vec2 worldLight = (v_LightCoord - VS_LIGHT_COORD_OFFSET) * 16.0;
    vec2 ships = vs_lightOfShips(worldLight.y, v_CameraRelWorldPos, u_VsRenderOrigin, v_WorldNormal);
    vec2 lightCoord = vs_terrainLight(worldLight, ships, v_CameraRelWorldPos, u_VsRenderOrigin,
        v_WorldNormal, shipLight) / 16.0 + VS_LIGHT_COORD_OFFSET;

#ifdef VS_SODIUM_09
    vec4 lightSample = texture(u_LightTex, clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)));
#else
#ifndef VS_SHIP_SHADOW_MAP
    vec4 lightSample = texture(u_LightTex, clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)));
#else
    vec4 lightSample = vs_shipShadowLight(u_LightTex,
        clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)),
        v_CameraRelWorldPos + vec3(u_VsRenderOrigin) + v_WorldNormal * 0.04, v_WorldNormal);
#endif
#endif

    // Tint x lightmap. AO and shade are applied below as a single combined multiplier so vanilla world
    // AO and ship-to-world AO stack the way vanilla's per-vertex averaging would, instead of multiplying
    // independently.
    diffuseColor.rgb *= v_Color.rgb * lightSample.rgb;

    // Combined AO + shade. v_Color.a is PURE vanilla AO (no shade); ship AO comes from
    // vsao_shipAo(). Combine the two AO sources additively — vanilla's per-vertex averaging compounds
    // overlap that way (two op cells at a corner -> loss 0.2 + 0.2 = 0.4, not 0.8 x 0.8 = 0.64). Floor
    // 0.2 matches sodium's deepest AO value for opaque blocks. Face shade (UP=1, DOWN=0.5, N/S=0.8,
    // E/W=0.6) is applied after, mirroring sodium's applySidedBrightness step. Slot 6/7
    // (unshaded/fullbright) skip both AO and shade via v_IsShaded.
    float ao = v_Color.a;
#ifdef VS_SODIUM_09
    // 2 is a light-emitting block: face shade, but no AO of either kind.
#else
    float shipAo = (v_IsShaded == 1)
            ? vsao_shipAo(v_CameraRelWorldPos + vec3(u_VsRenderOrigin), v_WorldNormal, -1)
            : 1.0;
    // 2 is a light-emitting block: face shade, but no AO of either kind (shipAo is 1 for it above).
#endif
    if (v_IsShaded != 0) {
#ifdef VS_SODIUM_09
        float shipAo = v_IsShaded == 1
            ? vsao_shipAo(v_CameraRelWorldPos + vec3(u_VsRenderOrigin), v_WorldNormal, -1) : 1.0;
#endif
        float combined = max(0.4, ao - (1.0 - shipAo)); // vanilla's deepest AO, see vsao_shipAo
        float shade = 1.0;
        if (v_WorldNormal.y < -0.5)          shade = 0.5; // DOWN
        else if (abs(v_WorldNormal.y) > 0.5) shade = 1.0; // UP
        else if (abs(v_WorldNormal.x) > 0.5) shade = 0.6; // EAST / WEST
        else                                 shade = 0.8; // NORTH / SOUTH
        diffuseColor.rgb *= combined * shade;
    } else {
        diffuseColor.rgb *= ao;
    }


#ifdef VS_SODIUM_09
    fragColor = _linearFog(diffuseColor, v_FragDistance, u_FogColor, u_EnvironmentFog, u_RenderFog, v_FadeFactor);
#else

    fragColor = _linearFog(diffuseColor, v_FragDistance, u_FogColor, u_FogStart, u_FogEnd);
#endif

#ifdef VS_DEBUG_FLOOD
    // ===== Debug paint =====================================================================
    // Written OVER the finished fragColor rather than returning early: an early return lets the compiler
    // dead-code-eliminate the earlier texture reads, and sodium's bindUniform then throws
    // "No uniform exists with name: u_BlockTex" at link time. The 1e-4 term keeps them all live.
    {
        float dbgFlood = max(shipLight, 0.0);
#if VS_DEBUG_FLOOD == 2
        // Mode 2 — accuracy against vanilla. RED = the vanilla block-light level already baked into this
        // fragment's lightmap UV, GREEN = the flooded ship light. Put a world glowstone beside a ship one at the
        // same height and the two fields should have the same shape and magnitude: agreement reads yellow,
        // red-only is light the flood failed to reproduce, green-only is light it invented.
        float dbgVanilla = max(0.0, (v_LightCoord.x - VS_LIGHT_COORD_OFFSET) * 16.0);
        fragColor = vec4(clamp(dbgVanilla / 15.0, 0.0, 1.0),
                         clamp(dbgFlood / 15.0, 0.0, 1.0),
                         0.0, 1.0) + fragColor * 1.0e-4;
#else
        // Mode 1 — leak hunt. GREEN = light the flood justifies, RED = light applied on top of that
        // (the leak), BLUE = fragment outside every tracked section so the gate cannot act at all.
        float dbgLeak = max(0.0, shipLight - dbgFlood);
        fragColor = vec4(clamp(dbgLeak / 8.0, 0.0, 1.0),
                         clamp(dbgFlood / 15.0, 0.0, 1.0),
                         (shipLight < 0.0 && shipLight > 0.0) ? 1.0 : 0.0,
                         1.0) + fragColor * 1.0e-4;
#endif
    }
#endif
}
