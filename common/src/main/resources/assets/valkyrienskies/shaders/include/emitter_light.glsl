// The light of ships' lamps by distance alone, where there are no compute shaders to flood it: nothing stops it.
//
// Per-frame ship emitter list, two RGBA32F texels each:
//   texel 2i:   vec4(worldX, worldY, worldZ, lightLevel)
//   texel 2i+1: vec4(qx, qy, qz, qw)   ship-to-world rotation quaternion
// The distance is a Manhattan one in the frame of the ship the lamp is on, so the octahedral bubble of light turns with the hull.
uniform samplerBuffer u_VsShipEmitters;
uniform int u_VsShipEmitterCount;

// VsShipEmitterList.MAX_RENDER_EMITTERS: with more the nearest to the camera are these, and they fade out towards the last.
const int VS_EMITTER_LOOP_CAP = 128;

#ifndef VS_SODIUM_09
#import <valkyrienskies:include/emitter_groups.glsl>
#endif

float vs_oneEmitterLight(int i, vec3 worldPos) {
    vec4 e = texelFetch(u_VsShipEmitters, i * 2);
    vec4 q = texelFetch(u_VsShipEmitters, i * 2 + 1);
    vec3 v = worldPos - e.xyz;
    // By the inverse of q.
    vec3 offset = v + 2.0 * cross(-q.xyz, cross(-q.xyz, v) + q.w * v);
    return max(0.0, e.w - (abs(offset.x) + abs(offset.y) + abs(offset.z)));
}

// Block light, in levels, that ships' lamps cast at worldPos.
float vs_shipEmitterLight(vec3 worldPos) {
    float light = 0.0;
    int n = min(u_VsShipEmitterCount, VS_EMITTER_LOOP_CAP);
#ifdef VS_SODIUM_09
    for (int i = 0; i < n; i++) light = max(light, vs_oneEmitterLight(i, worldPos));
#else
    if (n <= 0) return light;
    // Group bounds are world AABBs grown by the light level; outside one there is none.
    int mode = vs_emitterBoundsMode(u_VsShipEmitters, worldPos, n);
    if (mode < 0) return light;
    for (int first = 0; first < n; first += 8) {
        if (mode != 0 && vs_emitterGroupOutside(u_VsShipEmitters, worldPos, first / 8)) continue;
        for (int i = first; i < min(first + 8, n); i++) light = max(light, vs_oneEmitterLight(i, worldPos));
    }
#endif
    return light;
}
