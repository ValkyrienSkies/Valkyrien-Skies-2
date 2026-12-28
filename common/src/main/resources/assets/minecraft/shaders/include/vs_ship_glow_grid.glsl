#moj_import <vs_emitter_groups.glsl>
uniform samplerBuffer u_VsShipEmitters;   // texel 2i = vec4(worldXYZ, lightLevel); 2i+1 = rotation quat
uniform int u_VsShipEmitterCount;

float vs_shipGlowSmooth(vec3 worldPos, vec3 faceNormal) {
    return vs_emitterLight(u_VsShipEmitters, worldPos, u_VsShipEmitterCount);
}
