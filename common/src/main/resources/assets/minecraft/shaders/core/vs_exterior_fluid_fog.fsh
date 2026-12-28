#version 150

uniform sampler2D SceneDepth;
uniform sampler3D WorldWater;
uniform mat4 InverseViewProjection;
uniform vec3 CameraInWaterGrid;
uniform vec3 WaterGridOffset;
uniform vec3 WaterFogColor;
uniform float FogStrength;
uniform int DistanceOnly;
in vec2 texCoord;
out vec4 fragColor;

vec3 valkyrienair_CamRelPos;
#define VS_FLUID_ATLAS_ONLY
#moj_import <vs_fluid_occlusion.glsl>

float lastDryDistance(vec3 direction, float distance, out ivec2 masks) {
    masks = ivec2(-1);
    float last = 0.0;
    for (int ship = 0; ship < VsFluidOverflowCount; ship++) {
        vec3 minimum = vs_fluidDescriptor(ship, 0).xyz;
        vec3 maximum = vs_fluidDescriptor(ship, 1).xyz;
        minimum.y += VS_FLUID_SAMPLE_EPSILON;
        maximum.y += VS_FLUID_SAMPLE_EPSILON;
        float enter = 0.0, exit = distance;
        for (int axis = 0; axis < 3; axis++) {
            if (abs(direction[axis]) < 0.0000001) {
                if (minimum[axis] > 0.0 || maximum[axis] < 0.0) exit = -1.0;
            } else {
                float a = minimum[axis] / direction[axis], b = maximum[axis] / direction[axis];
                enter = max(enter, min(a, b)); exit = min(exit, max(a, b));
            }
        }
        if (exit >= enter) {
            if (masks.x < 0) masks.x = ship;
            masks.y = ship;
            last = max(last, exit);
        }
    }
    return last + 0.001;
}

struct DryMask {
    vec4 grid;
    mat4 toShip;
    vec3 camera;
    int offset;
};

DryMask dryMask(int ship) {
    mat4 toShip = mat4(vec4(vs_fluidDescriptor(ship, 4).xyz, 0.0),
        vec4(vs_fluidDescriptor(ship, 5).xyz, 0.0), vec4(vs_fluidDescriptor(ship, 6).xyz, 0.0),
        vec4(0.0, 0.0, 0.0, 1.0));
    int offset = int(vs_fluidDescriptor(ship, 0).w) + int(vs_fluidDescriptor(ship, 1).w) * 65536;
    return DryMask(vs_fluidDescriptor(ship, 2), toShip, vs_fluidDescriptor(ship, 3).xyz, offset);
}

int drySamples(DryMask mask, vec3 direction, float start, float span) {
    int sampleCount = 4;
    if (mask.grid.w == 0.0) {
        vec3 bias = vec3(0.0, VS_FLUID_SAMPLE_EPSILON, 0.0);
        vec3 first = mat3(mask.toShip) * (direction * (start + span * 0.125) - bias) + mask.camera;
        vec3 last = mat3(mask.toShip) * (direction * (start + span * 0.875) - bias) + mask.camera;
        if (all(equal(floor(first), floor(last)))) sampleCount = 1;
    }
    int bits = 0;
    for (int i = 0; i < sampleCount; i++) {
        valkyrienair_CamRelPos = direction * (start + span * (float(i) + 0.5) * 0.25);
        bool dry = vs_shouldCullFluidAtOffset(VsFluidOverflowDescriptors, mask.grid.xyz, mask.camera,
            mask.toShip, int(mask.grid.w), mask.offset);
        if (dry) bits |= 1 << i;
    }
    return sampleCount == 1 ? bits * 15 : bits;
}

int drySamplesAcrossShips(ivec2 masks, vec3 direction, float start, float end, float span) {
    vec3 bias = vec3(0.0, VS_FLUID_SAMPLE_EPSILON, 0.0);
    vec3 a = direction * start - bias, b = direction * end - bias;
    vec3 minimum = min(a, b), maximum = max(a, b);
    int bits = 0;
    for (int ship = masks.x; ship <= masks.y && bits != 15; ship++) {
        if (any(lessThan(maximum, vs_fluidDescriptor(ship, 0).xyz)) ||
            any(greaterThanEqual(minimum, vs_fluidDescriptor(ship, 1).xyz))) continue;
        bits |= drySamples(dryMask(ship), direction, start, span);
    }
    return bits;
}

float traceWater(vec3 direction, float distance, ivec2 masks, float dryLimit, bool singleMask) {
    DryMask single;
    if (singleMask) single = dryMask(masks.x);
    ivec3 cell = ivec3(floor(CameraInWaterGrid));
    vec3 stepDirection = sign(direction);
    vec3 reciprocal = 1.0 / max(abs(direction), vec3(0.0000001));
    vec3 nextBoundary = (vec3(cell) + max(stepDirection, vec3(0.0)) - CameraInWaterGrid) *
        stepDirection * reciprocal;
    if (abs(direction.x) < 0.0000001) nextBoundary.x = 1e30;
    if (abs(direction.y) < 0.0000001) nextBoundary.y = 1e30;
    if (abs(direction.z) < 0.0000001) nextBoundary.z = 1e30;
    float start = 0.0;
    float wetDistance = 0.0;
    float lastWetEnd = -1.0;
    bool throughHull = false;
    for (int iteration = 0; iteration < 148 && start < distance; iteration++) {
        if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, textureSize(WorldWater, 0)))) break;
        float end = min(distance, min(nextBoundary.x, min(nextBoundary.y, nextBoundary.z)));
        float height = texelFetch(WorldWater, (cell + ivec3(WaterGridOffset)) % textureSize(WorldWater, 0), 0).r;
        float wetStart = start, wetEnd = end;
        if (height > 0.0) {
            float surface = float(cell.y) + height;
            if (abs(direction.y) < 0.0000001) {
                if (CameraInWaterGrid.y >= surface) wetEnd = wetStart;
            } else {
                float crossing = (surface - CameraInWaterGrid.y) / direction.y;
                if (direction.y > 0.0) wetEnd = min(wetEnd, crossing);
                else wetStart = max(wetStart, crossing);
            }
            float span = max(0.0, wetEnd - wetStart);
            if (span > 0.0) {
                if (wetStart > lastWetEnd + 0.0001) throughHull = false;
                lastWetEnd = wetEnd;
            }
            if (wetStart > dryLimit) {
                if (!throughHull && span > 0.0) break;
                wetDistance += span;
            } else if (span > 0.0) {
                int bits = singleMask ? drySamples(single, direction, wetStart, span)
                    : drySamplesAcrossShips(masks, direction, wetStart, wetEnd, span);
                for (int i = 0; i < 4; i++) {
                    if ((bits & (1 << i)) != 0) throughHull = true;
                    else if (throughHull) wetDistance += span * 0.25;
                }
            }
        }
        if (nextBoundary.x <= nextBoundary.y && nextBoundary.x <= nextBoundary.z) {
            cell.x += int(stepDirection.x); nextBoundary.x += reciprocal.x;
        } else if (nextBoundary.y <= nextBoundary.z) {
            cell.y += int(stepDirection.y); nextBoundary.y += reciprocal.y;
        } else {
            cell.z += int(stepDirection.z); nextBoundary.z += reciprocal.z;
        }
        start = end;
    }
    return wetDistance;
}

void main() {
    float depth = texture(SceneDepth, texCoord).r;
    vec4 endpoint = InverseViewProjection * vec4(texCoord * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec3 ray = endpoint.xyz / endpoint.w;
    float distance = min(length(ray), 48.0);
    if (distance < 0.0001) { fragColor = vec4(0.0); return; }
    vec3 direction = normalize(ray);
    if (VsFluidOcclusionEnabled <= 0.5) { fragColor = vec4(0.0); return; }
    ivec2 masks;
    float dryLimit = lastDryDistance(direction, distance, masks);
    if (masks.x < 0) { fragColor = vec4(0.0); return; }
    float wetDistance;
    if (masks.x == masks.y) wetDistance = traceWater(direction, distance, masks, dryLimit, true);
    else wetDistance = traceWater(direction, distance, masks, dryLimit, false);
    wetDistance *= FogStrength;
    fragColor = DistanceOnly != 0 ? vec4(wetDistance, 0.0, 0.0, 1.0)
        : vec4(WaterFogColor, 1.0 - exp(-wetDistance * 0.075));
}
