#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;
#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING)
in vec3 Normal;
#endif

#ifdef VS_BATCHED_SPECIALIZED
uniform mat4 ModelViewMat;
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING)
uniform mat4 u_VsLocalToCameraRel;
#endif
#if !defined(VS_DYNAMIC_LIGHT) && !defined(VS_SHIP_GLOW) && !defined(VS_SHIP_SHADOWS)
uniform sampler2D Sampler2;
#endif
#else
uniform samplerBuffer ShipTransforms;
uniform int ShipIndex;
uniform mat3 IViewRotMat;
uniform vec3 u_VsCameraFrac;
#endif

uniform mat4 ProjMat;
uniform vec3 ChunkOffset;
#ifndef VS_BATCHED_SPECIALIZED
uniform vec3 vs_MaterialOrigin;
out vec3 vs_ShipPos;
#endif
uniform int FogShape;

out float vertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;

#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_LOD_OCCLUSION)
out vec3 v_VsViewPos;          // view-space position, for the LOD depth test
#endif
#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS)
out vec3 v_CameraRelWorldPos;  // worldPos - floor(camera); + u_VsRenderOrigin == abs world pos
out vec2 v_BakedLightCoord;    // ship-internal baked lightmap UV (from UV2)
flat out float v_Fullbright;   // 1.0 if the quad was baked emissive (UV2 == FULL_BRIGHT)
#endif
#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_BETTER_SHADING)
flat out float v_IsShaded;     // 1 for shaded faces.
#endif
#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING)
out vec3 v_InWorldNormal;
#endif

#ifndef VS_BATCHED_SPECIALIZED
mat4 vs_shipModelView() {
    int b = ShipIndex * 8;
    return mat4(
        texelFetch(ShipTransforms, b + 0),
        texelFetch(ShipTransforms, b + 1),
        texelFetch(ShipTransforms, b + 2),
        texelFetch(ShipTransforms, b + 3));
}

mat4 vs_shipLocalToCameraRel() {
    int b = ShipIndex * 8 + 4;
    return mat4(
        texelFetch(ShipTransforms, b + 0),
        texelFetch(ShipTransforms, b + 1),
        texelFetch(ShipTransforms, b + 2),
        texelFetch(ShipTransforms, b + 3));
}
#endif

void main() {
#ifdef VS_BATCHED_SPECIALIZED
    mat4 modelView = ModelViewMat;
#else
    vs_ShipPos = Position + vs_MaterialOrigin;
    mat4 modelView = vs_shipModelView();
#endif
    vec3 pos = Position + ChunkOffset;
    vec4 viewPos = modelView * vec4(pos, 1.0);
    gl_Position = ProjMat * viewPos;

#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_LOD_OCCLUSION)
    v_VsViewPos = viewPos.xyz;
#endif

    vertexDistance = fog_distance(modelView, pos, FogShape);
    texCoord0 = UV0;

#if !defined(VS_BATCHED_SPECIALIZED) || defined(VS_BETTER_SHADING)
    v_IsShaded = Color.a == 0.0 ? 0.0 : 1.0;
#endif

#if !defined(VS_BATCHED_SPECIALIZED)
    mat4 localToCameraRel = vs_shipLocalToCameraRel();
    v_InWorldNormal = mat3(localToCameraRel) * Normal;
    v_CameraRelWorldPos = (localToCameraRel * vec4(pos, 1.0)).xyz;
    v_BakedLightCoord = clamp(vec2(UV2) / 256.0, vec2(1.0 / 32.0), vec2(31.0 / 32.0));
    v_Fullbright = (UV2.x >= 240 && UV2.y >= 240) ? 1.0 : 0.0;
    vertexColor = vec4(Color.rgb, Color.a == 0.0 ? 1.0 : Color.a);
#else
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_GLOW) || defined(VS_SHIP_SHADOWS)
    v_CameraRelWorldPos = (u_VsLocalToCameraRel * vec4(pos, 1.0)).xyz;
    v_BakedLightCoord = clamp(vec2(UV2) / 256.0, vec2(1.0 / 32.0), vec2(31.0 / 32.0));
    v_Fullbright = (UV2.x >= 240 && UV2.y >= 240) ? 1.0 : 0.0;
    vertexColor = vec4(Color.rgb, Color.a == 0.0 ? 1.0 : Color.a);
#else
    vec2 lightUv = (UV2.x >= 240 && UV2.y >= 240)
        ? vec2(31.0 / 32.0)
        : clamp(vec2(UV2) / 256.0, vec2(1.0 / 32.0), vec2(31.0 / 32.0));
    vertexColor = vec4(Color.rgb * texture(Sampler2, lightUv).rgb, Color.a == 0.0 ? 1.0 : Color.a);
#endif
#if defined(VS_DYNAMIC_LIGHT) || defined(VS_SHIP_SHADOWS) || defined(VS_BETTER_SHADING)
    v_InWorldNormal = mat3(u_VsLocalToCameraRel) * Normal;
#endif
#endif
}
