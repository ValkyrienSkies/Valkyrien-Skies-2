// Ship emitter light for shader-pack terrain (IrisTerrainLightingShader, vertex stage). The same falloff the VS
// chunk shaders use without the flood: Manhattan distance in the emitter's own ship frame.
uniform samplerBuffer u_VsShipEmitters;
uniform int u_VsShipEmitterCount;

const int VS_IRIS_EMITTER_LOOP_CAP = 128;

vec3 vs_irisRotateInv(vec4 q, vec3 v) {
    vec3 n = -q.xyz;
    return v + 2.0 * cross(n, cross(n, v) + q.w * v);
}

// Block light, in levels, that ship emitters cast at worldPos.
float vs_irisTerrainShipLight(vec3 worldPos) {
    float light = 0.0;
    int count = min(u_VsShipEmitterCount, VS_IRIS_EMITTER_LOOP_CAP);
    for (int i = 0; i < count; ++i) {
        vec4 emitter = texelFetch(u_VsShipEmitters, i * 2);
        vec4 rotation = texelFetch(u_VsShipEmitters, i * 2 + 1);
        vec3 localDelta = vs_irisRotateInv(rotation, worldPos - emitter.xyz);
        float distanceToEmitter = abs(localDelta.x) + abs(localDelta.y) + abs(localDelta.z);
        light = max(light, emitter.w - distanceToEmitter);
    }
    return clamp(light, 0.0, 15.0);
}
