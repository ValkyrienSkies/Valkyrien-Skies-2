#version 330 core

#ifndef VS_BATCHED_SPECIALIZED
#define VS_LOD_OCCLUSION
#define VS_DYNAMIC_LIGHT
#define VS_SHIP_GLOW
#define VS_SHIP_SHADOWS
#define VS_BETTER_SHADING
#define VS_LEGACY_RUNTIME_GATES
#endif

#moj_import <fog.glsl>
#ifdef VS_BETTER_SHADING
#moj_import <fakelight.glsl>
#endif
#ifdef VS_DYNAMIC_LIGHT
#moj_import <vs_dynamic_light.glsl>
#endif
#ifdef VS_SHIP_GLOW
#moj_import <vs_ship_glow_grid.glsl>
#endif
#ifdef VS_SHIP_SHADOWS
#moj_import <vs_ship_shadows.glsl>
#endif
#ifdef VS_LOD_OCCLUSION
#moj_import <vs_lod_occlusion.glsl>
#endif

#ifndef VS_BATCHED_SPECIALIZED
#moj_import <vs_ship_materials.glsl>
uniform samplerBuffer ShipTransforms;
uniform ivec2 vs_ClipRange;
#endif

uniform sampler2D Sampler0;   // block atlas
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS)
uniform sampler2D Sampler2;   // lightmap
uniform ivec3 u_VsRenderOrigin;
#endif

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

#ifdef VS_LEGACY_RUNTIME_GATES
uniform int u_VsDynamicShipLighting;
uniform int u_VsShipToWorldLighting;
uniform int u_VsBetterShipShading;
#endif

in float vertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS)
in vec2 v_BakedLightCoord;
in vec3 v_CameraRelWorldPos;
flat in float v_Fullbright;
#endif
#ifdef VS_LOD_OCCLUSION
in vec3 v_VsViewPos;
#endif
#ifdef VS_BETTER_SHADING
flat in float v_IsShaded;
#endif
#if defined(VS_BATCHED_SPECIALIZED) && (defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING))
in vec3 v_InWorldNormal;
#endif

out vec4 fragColor;

#ifndef VS_BATCHED_SPECIALIZED
void vs_clipShipPiece() {
    for (int i = 0; i < vs_ClipRange.y; ++i) {
        vec4 plane = texelFetch(ShipTransforms, vs_ClipRange.x + i);
        if (dot(plane.xyz, v_CameraRelWorldPos) + plane.w < 0.0) discard;
    }
}

void vs_lightShipFallback(inout vec4 color) {
    vec3 v_WorldNormal = normalize(cross(dFdx(v_CameraRelWorldPos), dFdy(v_CameraRelWorldPos)));
    if (!gl_FrontFacing) v_WorldNormal = -v_WorldNormal;
    vec3 relPos = v_CameraRelWorldPos - v_WorldNormal * 0.02;
    vec3 worldPos = vec3(ivec3(floor(relPos)) + u_VsRenderOrigin) + fract(relPos);

    vec2 lightCoord = clamp(v_BakedLightCoord, 1.0 / 32.0, 31.0 / 32.0);
    float worldAo = 1.0;
    if (v_Fullbright > 0.5) {
        lightCoord = vec2(31.0 / 32.0);
    } else {
        if (u_VsDynamicShipLighting != 0) {
            VsLightAo vsLight;
            vsLight.light = vec2(0.0);
            vsLight.ao = 1.0;
            if (vs_lightSmooth(worldPos, v_WorldNormal, vsLight)) {
                lightCoord = vec2(max(vsLight.light.x, v_BakedLightCoord.x), vsLight.light.y);
                worldAo = vsLight.ao;
            } else {
                vec2 flatLight;
                if (vs_lightFlat(worldPos, flatLight)) {
                    lightCoord = vec2(max(flatLight.x, v_BakedLightCoord.x), flatLight.y);
                }
            }
        }
        if (u_VsShipToWorldLighting != 0) {
            float shipGlow = vs_shipGlowSmooth(worldPos, vec3(0.0));
            if (shipGlow > 0.0) {
                lightCoord.x = max(lightCoord.x, (shipGlow + 0.5) / 16.0);
            }
        }
    }

    vec4 lightSample = v_Fullbright < 0.5
        ? vs_shipShadowLight(Sampler2, lightCoord, worldPos + v_WorldNormal * 0.06, v_WorldNormal)
        : texture(Sampler2, lightCoord);
    color.rgb *= lightSample.rgb * worldAo;
    if (u_VsBetterShipShading != 0 && v_IsShaded > 0.5) {
        color.rgb *= vanillaShadeFromNormal(v_WorldNormal);
    }
}
#endif

noperspective in vec2 v_VsMotion;
layout(location = 1) out vec4 vsMotion;

void main() {
#ifdef VS_LOD_OCCLUSION
    if (vs_behindLodTerrain(v_VsViewPos)) {
        discard;
    }
#endif

#ifndef VS_BATCHED_SPECIALIZED
    vs_clipShipPiece();
    vec4 color = vs_shipAtlasColor(Sampler0, texCoord0) * vertexColor * ColorModulator;
    vs_lightShipFallback(color);
    vs_applyShipMaterial(color);
#else
    vec4 color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING)
    vec3 v_WorldNormal = normalize(v_InWorldNormal);
    if (!gl_FrontFacing) v_WorldNormal = -v_WorldNormal;
#endif

#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS)
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS)
    vec3 relPos = v_CameraRelWorldPos - v_WorldNormal * 0.02;
#else
    vec3 relPos = v_CameraRelWorldPos;
#endif
    vec3 worldPos = vec3(ivec3(floor(relPos)) + u_VsRenderOrigin) + fract(relPos);

    vec2 lightCoord = clamp(v_BakedLightCoord, 1.0 / 32.0, 31.0 / 32.0);
    float worldAo = 1.0;
    if (v_Fullbright > 0.5) {
        lightCoord = vec2(31.0 / 32.0);
    } else {
#ifdef VS_DYNAMIC_LIGHT
        {
            VsLightAo vsLight;
            vsLight.light = vec2(0.0);
            vsLight.ao = 1.0;
            if (vs_lightSmooth(worldPos, v_WorldNormal, vsLight)) {
                lightCoord = vec2(max(vsLight.light.x, v_BakedLightCoord.x), vsLight.light.y);
                worldAo = vsLight.ao;
            } else {
                vec2 flatLight;
                if (vs_lightFlat(worldPos, flatLight)) {
                    lightCoord = vec2(max(flatLight.x, v_BakedLightCoord.x), flatLight.y);
                }
            }
        }
#endif
#ifdef VS_SHIP_GLOW
        {
            float shipGlow = vs_shipGlowSmooth(worldPos, vec3(0.0));
            if (shipGlow > 0.0) {
                lightCoord.x = max(lightCoord.x, (shipGlow + 0.5) / 16.0);
            }
        }
#endif
    }

#ifdef VS_SHIP_SHADOWS
    vec4 lightSample = v_Fullbright < 0.5
        ? vs_shipShadowLight(Sampler2, lightCoord, worldPos + v_WorldNormal * 0.06, v_WorldNormal)
        : texture(Sampler2, lightCoord);
#else
    vec4 lightSample = texture(Sampler2, lightCoord);
#endif
    color.rgb *= lightSample.rgb * worldAo;
#endif

#ifdef VS_BETTER_SHADING
    if (v_IsShaded > 0.5) {
        color.rgb *= vanillaShadeFromNormal(v_WorldNormal);
    }
#endif
#endif
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
    // b marks the pixel as ship and a is the depth it was drawn at, which the consumer checks
    // against the scene depth to tell whether something drawn later has covered it.
    vsMotion = vec4(v_VsMotion, 1.0, gl_FragCoord.z);
}
