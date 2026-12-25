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

float lastDryDistance(vec3 direction, float distance, out int mask) {
    mask = -1;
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
            mask = mask == -1 ? ship : -2;
            last = max(last, exit);
        }
    }
    return last + 0.001;
}

void main() {
    float depth = texture(SceneDepth, texCoord).r;
    vec4 endpoint = InverseViewProjection * vec4(texCoord * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec3 ray = endpoint.xyz / endpoint.w;
    float distance = min(length(ray), 48.0);
    if (distance < 0.0001) { fragColor = vec4(0.0); return; }
    vec3 direction = normalize(ray);
    int mask = -1;
    float dryLimit = 0.0;
    if (VsFluidOcclusionEnabled > 0.5) dryLimit = lastDryDistance(direction, distance, mask);
    if (mask == -1) { fragColor = vec4(0.0); return; }
    bool singleMask = mask >= 0;
    vec4 grid;
    mat4 toShip;
    vec3 localCamera;
    int offset;
    if (singleMask) {
        grid = vs_fluidDescriptor(mask, 2);
        toShip = mat4(vec4(vs_fluidDescriptor(mask, 4).xyz, 0.0),
            vec4(vs_fluidDescriptor(mask, 5).xyz, 0.0), vec4(vs_fluidDescriptor(mask, 6).xyz, 0.0),
            vec4(0.0, 0.0, 0.0, 1.0));
        localCamera = vs_fluidDescriptor(mask, 3).xyz;
        offset = int(vs_fluidDescriptor(mask, 0).w) + int(vs_fluidDescriptor(mask, 1).w) * 65536;
    }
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
                if (throughHull) wetDistance += span;
            } else if (span > 0.0) {
                bool oneVoxel = false;
                if (singleMask && grid.w == 0.0) {
                    vec3 bias = vec3(0.0, VS_FLUID_SAMPLE_EPSILON, 0.0);
                    vec3 first = mat3(toShip) * (direction * (wetStart + span * 0.125) - bias) + localCamera;
                    vec3 last = mat3(toShip) * (direction * (wetStart + span * 0.875) - bias) + localCamera;
                    oneVoxel = all(equal(floor(first), floor(last)));
                }
                bool dry = false;
                for (int i = 0; i < 4; i++) {
                    if (i == 0 || !oneVoxel) {
                        valkyrienair_CamRelPos = direction * (wetStart + span * (float(i) + 0.5) * 0.25);
                        dry = singleMask ? vs_shouldCullFluidAtOffset(VsFluidOverflowDescriptors,
                            grid.xyz, localCamera, toShip, int(grid.w), offset) : vs_shouldCullOverflow(VsFluidOverflowDescriptors);
                    }
                    if (dry) throughHull = true;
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
    wetDistance *= FogStrength;
    fragColor = DistanceOnly != 0 ? vec4(wetDistance, 0.0, 0.0, 1.0)
        : vec4(WaterFogColor, 1.0 - exp(-wetDistance * 0.075));
}
