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
#import <valkyrienskies:include/emitter_groups.glsl>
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
// Buffer texture (RGBA32F) — TWO texels per ship emitter:
//   texel 2i:   vec4(worldX, worldY, worldZ, lightLevel)
//   texel 2i+1: vec4(qx, qy, qz, qw)   ship-to-world rotation quaternion
// The quaternion's inverse rotates the world-frame fragment-to-emitter offset into the emitter's owning
// ship local frame, so the Manhattan light bubble visibly rotates with the hull.
#ifndef VS_FLOOD_GRID
uniform samplerBuffer u_VsShipEmitters;
uniform int u_VsShipEmitterCount;
#endif

// Inverse-rotate v by quaternion q (i.e., apply q^-1 = (-q.xyz, q.w) to v). Used to express world-frame
// offsets in the owning ship's local frame so the SDF / distance metrics line up with the ship's axes.
vec3 vs_quatRotateInv(vec4 q, vec3 v) {
    vec3 qNeg = -q.xyz;
    return v + 2.0 * cross(qNeg, cross(qNeg, v) + q.w * v);
}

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

// Loop bound for the per-fragment emitter scan. Should match VsShipEmitterList.MAX_EMITTERS — 1024
// entries fit but is excessive per fragment; 128 is plenty for typical scenes (ships rarely have that
// many torches in the inner radius). Excess emitters in the buffer beyond this cap are silently ignored
// at fragment time.
const int VS_EMITTER_LOOP_CAP = 128;

// Distance-attenuated max ship-emitter contribution at this fragment's world position, as a Manhattan
// falloff measured in the emitter's OWN SHIP frame, so the octahedral light bubble turns with the hull.
//
// It is tempting to measure this in world axes instead, on the reasoning that light which has left the
// ship travels the world grid — and that does make the field agree with the flood, which is a world-grid
// BFS. But it also pins the bubble to the world axes while the ship turns underneath it, which reads as
// the lighting sliding off the ship. The bubble turning with the hull is the intended look.
//
// Keeping the ship frame means this field and the flood no longer agree in open air, so the gate below
// cannot be a min() against it. See the gate for how the two are reconciled.//
// Returns BOTH metrics. .x is the ship-frame value, the brightness actually drawn. .y is the same
// falloff measured in world axes -- not drawn, but it is the metric the flood uses, so it is what the
// flood's output has to be judged against. The gate below needs both.
#ifndef VS_FLOOD_GRID
vec2 vs_shipEmitterLight(vec3 worldPos) {
    float maxShip = 0.0;
    float maxWorld = 0.0;
    int n = min(u_VsShipEmitterCount, VS_EMITTER_LOOP_CAP);
#ifdef VS_SODIUM_09
    for (int i = 0; i < n; i++) {
        vec4 e = texelFetch(u_VsShipEmitters, i * 2);
        vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
        vec3 offset = worldPos - e.xyz;
        vec3 offset_ship = vs_quatRotateInv(q, offset);
        float distShip = abs(offset_ship.x) + abs(offset_ship.y) + abs(offset_ship.z);
        float distWorld = abs(offset.x) + abs(offset.y) + abs(offset.z);
        maxShip = max(maxShip, max(0.0, e.w - distShip));
        maxWorld = max(maxWorld, max(0.0, e.w - distWorld));
#else
    if (n <= 0) return vec2(0.0);
    // Group bounds are world AABBs grown by the light level; outside one, both metrics are zero too.
    int mode = vs_emitterBoundsMode(u_VsShipEmitters, worldPos, n);
    if (mode < 0) return vec2(0.0);
    for (int first = 0; first < n; first += 8) {
        if (mode != 0 && vs_emitterGroupOutside(u_VsShipEmitters, worldPos, first / 8)) continue;
        for (int i = first; i < min(first + 8, n); i++) {
            vec4 e = texelFetch(u_VsShipEmitters, i * 2);
            vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
            vec3 offset = worldPos - e.xyz;
            vec3 offset_ship = vs_quatRotateInv(q, offset);
            float distShip = abs(offset_ship.x) + abs(offset_ship.y) + abs(offset_ship.z);
            float distWorld = abs(offset.x) + abs(offset.y) + abs(offset.z);
            maxShip = max(maxShip, max(0.0, e.w - distShip));
            maxWorld = max(maxWorld, max(0.0, e.w - distWorld));
        }
#endif
    }
    return vec2(maxShip, maxWorld);
}
#endif

#ifdef VS_FLOOD_GRID
// Ships' shadow and lamps on world terrain: the fragment half. See the include.
// 0 when the flood could not be produced this frame; then there is no ship light at all, rather than what a grid nothing
// refreshed has.
uniform int u_VsFloodGridValid;
#import <valkyrienskies:include/vs_flood_sections.glsl>
#import <valkyrienskies:include/vs_ship_shade.glsl>
#endif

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

    vec2 lightCoord = v_LightCoord;
    vec3 worldPos = v_CameraRelWorldPos + vec3(u_VsRenderOrigin);
#ifdef VS_FLOOD_GRID
    // World and sky light that a ship's hull keeps from here: vanilla's light engine cannot see ships, so the
    // flood re-propagates both with them in the way and this is how far below vanilla that lands. Subtracted from
    // vanilla's own smooth light, so nothing changes wherever no ship blocks anything.
    float shipLight = 0.0;
    if (u_VsFloodGridValid != 0) {
        vec2 vsShips = vsf_shipsLight(v_CameraRelWorldPos, u_VsRenderOrigin, v_WorldNormal, (lightCoord.y - VS_LIGHT_COORD_OFFSET) * 16.0);
        shipLight = vsShips.y;
        vec2 vsDeficit = vec2(0.0, vsShips.x);
        if (vsf_asksFlood()) {
            // From the cells in front of the face only, smoothed as vanilla smooths light (see vsf_deficitVanilla).
            vec2 vsFlooded = vsf_deficitVanilla(worldPos, v_WorldNormal);
            vsDeficit = vec2(vsFlooded.x, mix(vsDeficit.y, vsFlooded.y, v_VsShadeFlood.x));
        }
        if (v_VsShadeFlood.y > 0.0) shipLight = mix(shipLight, max(vsf_floodTrilinear(worldPos), 0.0), v_VsShadeFlood.y);
        lightCoord = max(lightCoord - vsDeficit / 16.0, vec2(0.5 / 16.0));
    }
#endif

    // Ship light goes in as whichever is brighter, like any other block light. From the ships' own boxes and the flood, above;
    // without compute shaders from the list of emitters.
#ifndef VS_FLOOD_GRID
    // No compute support: the CPU path still supplies only the emitter list, so fall back to the
    // distance falloff. Unoccluded, as it always was on this path.
    float shipLight = vs_shipEmitterLight(worldPos).x;
#endif
#ifdef VS_DEBUG_FLOOD
    float vsf_debugApplied = shipLight;
    float vsf_debugFlood = shipLight;
#endif
    if (shipLight > 0.0) {
        float shipLightUv = shipLight / 16.0 + VS_LIGHT_COORD_OFFSET;
        lightCoord.x = max(lightCoord.x, shipLightUv);
    }

#ifdef VS_SODIUM_09
    vec4 lightSample = texture(u_LightTex, clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)));
#else
#ifndef VS_SHIP_SHADOW_MAP
    vec4 lightSample = texture(u_LightTex, clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)));
#else
    vec4 lightSample = vs_shipShadowLight(u_LightTex,
        clamp(lightCoord, vec2(WS_UV_MIN), vec2(WS_UV_MAX)), worldPos + v_WorldNormal * 0.04, v_WorldNormal);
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
        float dbgFlood = max(vsf_debugFlood, 0.0);
#if VS_DEBUG_FLOOD == 2
        // Mode 2 — accuracy against vanilla. RED = the vanilla block-light level already baked into this
        // fragment's lightmap UV, GREEN = the flooded ship light. Put a world glowstone beside a ship one at the
        // same height and the two fields should have the same shape and magnitude: agreement reads yellow,
        // red-only is light the flood failed to reproduce, green-only is light it invented.
        float dbgVanilla = max(0.0, v_LightCoord.x * 16.0 - 0.5);
        fragColor = vec4(clamp(dbgVanilla / 15.0, 0.0, 1.0),
                         clamp(dbgFlood / 15.0, 0.0, 1.0),
                         0.0, 1.0) + fragColor * 1.0e-4;
#else
        // Mode 1 — leak hunt. GREEN = light the flood justifies, RED = light applied on top of that
        // (the leak), BLUE = fragment outside every tracked section so the gate cannot act at all.
        float dbgLeak = max(0.0, vsf_debugApplied - dbgFlood);
        fragColor = vec4(clamp(dbgLeak / 8.0, 0.0, 1.0),
                         clamp(dbgFlood / 15.0, 0.0, 1.0),
                         (vsf_debugFlood < 0.0 && vsf_debugApplied > 0.0) ? 1.0 : 0.0,
                         1.0) + fragColor * 1.0e-4;
#endif
    }
#endif
}
