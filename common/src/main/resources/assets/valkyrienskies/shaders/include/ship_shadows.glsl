uniform sampler2DArray u_VsShipShadowMap;
uniform sampler2DArrayShadow u_VsShipShadowCompare;
uniform int u_VsShipShadowMapEnabled;
uniform vec3 u_VsShipShadowOrigin;
uniform vec2 u_VsShipShadowHeight;
uniform vec4 u_VsShipShadowCascades[3];
uniform float u_VsShipShadowStrength;
uniform float u_VsShipShadowSoftness;
uniform float u_VsShipShadowBlurGrowth;

// Compare four depths, then interpolate the results. Do not interpolate the depths.
// `beside`: a vertical receiver, which a ship's column shades only from above it. Where the ship in a texel's column
// reaches down to the receiver's height or lower (the bottom layers hold each column's lowest ship point), that ship
// stands beside the receiver, not over it, and leaves it the sky above it: it is lit, as vanilla's sky light would
// have it. Without this the side of a block next to a ship was shaded from the neighbour's top down.
float vs_shadowCompare(vec2 uv, int layer, vec2 receiverXZ, float depth, vec2 slope, float bias, bool beside) {
    vec2 size = vec2(textureSize(u_VsShipShadowMap, 0).xy);
    vec2 pixel = uv * size - 0.5;
    ivec2 first = ivec2(floor(pixel));
    vec2 weight = fract(pixel);
    vec4 map = u_VsShipShadowCascades[layer];
    vec4 visible;
    for (int i = 0; i < 4; i++) {
        ivec2 corner = ivec2(i & 1, (i >> 1) & 1);
        ivec2 texel = clamp(first + corner, ivec2(0), ivec2(size) - 1);
        float stored = texelFetch(u_VsShipShadowMap, ivec3(texel, layer), 0).r;
        vec2 sampleXZ = ((vec2(texel) + 0.5) / size * 2.0 - 1.0) * map.z + map.xy;
        float reference = depth + dot(slope, sampleXZ - receiverXZ) - bias;
        bool lit = stored >= 1.0 || reference <= stored;
        if (!lit && beside && texelFetch(u_VsShipShadowMap, ivec3(texel, layer + 3), 0).r >= reference) lit = true;
        visible[i] = lit ? 1.0 : 0.0;
    }
    return mix(mix(visible.x, visible.y, weight.x), mix(visible.z, visible.w, weight.x), weight.y);
}

void vs_checkBlocker(vec2 uv, int layer, bool hasBottomLayer, float invMapSpan,
    float depth, vec2 slope, float bias, float softness, float blurGrowth,
    vec2 tapOffset, float tapDist, bool beside,
    inout float rNear, inout float rFar, inout bool foundNear, inout bool foundFar) {
    vec2 sampleUV = uv + tapOffset * invMapSpan;
    float refDepth = depth + dot(slope, tapOffset) - bias;
    if (refDepth <= 0.0) return;
    float dTop = texture(u_VsShipShadowMap, vec3(sampleUV, float(layer))).r;
    if (dTop < refDepth) {
        // A ship beside a vertical receiver is no blocker; see vs_shadowCompare.
        if (beside && texture(u_VsShipShadowMap, vec3(sampleUV, float(layer + 3))).r >= refDepth) return;
        float sepTop = max(0.0, (refDepth - dTop) * u_VsShipShadowHeight.y);
        float radTop = min(8.0, softness + blurGrowth * sepTop);
        if (tapDist <= radTop) {
            rFar = max(rFar, radTop);
            foundFar = true;
            float radLow = radTop;
            if (hasBottomLayer) {
                float dBot = texture(u_VsShipShadowMap, vec3(sampleUV, float(layer + 3))).r;
                if (dBot > 0.0 && dBot < refDepth) {
                    float sepBot = max(0.0, (refDepth - dBot) * u_VsShipShadowHeight.y);
                    radLow = min(8.0, softness + blurGrowth * sepBot);
                }
            }
            if (tapDist <= radLow) {
                rNear = min(rNear, radLow);
                foundNear = true;
            }
        }
    }
}

// The filter's 16 taps: a sunflower spiral over the unit disk. Worked out rather than read from a table: a const vec2[]
// indexed in a loop is copied into local memory at the start of every fragment, filter or not. And looped over rather than
// written out: the driver inlines every call, and with each tap a call of its own a program took it 20 seconds to build.
vec2 vs_shadowDisk(int i) {
    float angle = float(i) * 2.39996323;
    return sqrt((float(i) + 0.5) / 16.0) * vec2(cos(angle), sin(angle));
}

// One disk-filter sample at offset `offset`, mirrored out of the receiver's face.
float vs_shadowDiskTap(vec2 offset, vec2 outward, vec2 uv, float radius, float invMapSpan, bool horizontal,
                       int layer, vec2 receiverXZ, float depth, vec2 slope, float bias, bool beside) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    vec2 sampleUV = uv + offset * radius * invMapSpan;
    if (horizontal) return texture(u_VsShipShadowCompare, vec4(sampleUV, float(layer), depth - bias));
    return vs_shadowCompare(sampleUV, layer, receiverXZ, depth, slope, bias, beside);
}

// One blocker tap at offset `offset`, mirrored out of the receiver's face, sampled at distance `dist`.
void vs_shadowBlockerTap(vec2 offset, vec2 outward, vec2 uv, int layer, bool hasBottomLayer, float invMapSpan,
                         float depth, vec2 slope, float bias, float softness, float blurGrowth, float dist,
                         bool beside, inout float rNear, inout float rFar, inout bool foundNear, inout bool foundFar) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    vec2 tapOffset = offset * dist;
    vs_checkBlocker(uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth,
        tapOffset, length(tapOffset), beside, rNear, rFar, foundNear, foundFar);
}

// One visibility ray at offset `offset`: the near radius first, then the far radius if the near ray is lit.
float vs_shadowRayTap(vec2 offset, vec2 outward, vec2 uv, int layer, bool horizontal, vec2 receiverXZ,
                      float depth, vec2 slope, float bias, float rNear, float rFar, bool useNear, bool useFar,
                      float invMapSpan, float softness, float blurGrowth, bool beside) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    float rayVis = 1.0;
    if (useNear) {
        vec2 nearUV = uv + offset * rNear * invMapSpan;
        rayVis = horizontal
            ? texture(u_VsShipShadowCompare, vec4(nearUV, float(layer), depth - bias))
            : vs_shadowCompare(nearUV, layer, receiverXZ, depth, slope, bias, beside);
    }
    if (useFar && rayVis > 0.0) {
        vec2 farOffset = offset * rFar;
        float farDist = length(farOffset);
        float minFarHeight = max(0.0, (farDist - softness) / blurGrowth - 0.25);
        float farDepthShift = minFarHeight / u_VsShipShadowHeight.y;
        vec2 farUV = uv + farOffset * invMapSpan;
        if (horizontal) {
            float farRef = depth - bias - farDepthShift;
            float farVis = farRef <= 0.0 ? 1.0 : texture(u_VsShipShadowCompare, vec4(farUV, float(layer), farRef));
            rayVis = min(rayVis, farVis);
        } else {
            float farVis = vs_shadowCompare(farUV, layer, receiverXZ, depth, slope, bias + farDepthShift, beside);
            rayVis = min(rayVis, farVis);
        }
    }
    return rayVis;
}

float vs_shadowCascade(vec3 pos, vec3 normal, int layer) {
    vec4 map = u_VsShipShadowCascades[layer];
    float invMapSpan = 1.0 / (2.0 * map.z);
    float texelSize = 2.0 * map.z / float(textureSize(u_VsShipShadowMap, 0).x);
    vec2 receiverXZ = pos.xz + normal.xz * (2.0 * texelSize);
    vec2 uv = (receiverXZ - map.xy) * invMapSpan + 0.5;
    float depth = (u_VsShipShadowHeight.x - pos.y) / u_VsShipShadowHeight.y;
    if (depth <= 0.0) return 1.0;
    // Compare on the receiving plane to keep a tilted deck from shadowing itself.
    float normalY = normal.y < 0.0 ? min(normal.y, -0.0001) : max(normal.y, 0.0001);
    vec2 slope = clamp(normal.xz / normalY, -64.0, 64.0);
    slope *= smoothstep(0.05, 0.2, abs(normal.y));
    slope /= u_VsShipShadowHeight.y;
    float bias = 0.025 / u_VsShipShadowHeight.y;
    float softness = max(u_VsShipShadowSoftness, 0.0);
    vec2 outward = vec2(0.0);
    float outwardLen = length(normal.xz);
    if (abs(normal.y) < 0.5 && outwardLen > 0.0) outward = normal.xz / outwardLen;
    bool hasBottomLayer = textureSize(u_VsShipShadowMap, 0).z >= 6;
    // A vertical receiver is shaded only by ships over it, never by one standing beside it; see vs_shadowCompare.
    bool beside = hasBottomLayer && outward != vec2(0.0);
    // A horizontal plane uses one filtered depth comparison for all four texels. A vertical one compares each texel
    // itself, to see where the ship in it reaches down to.
    bool horizontal = !beside && all(equal(slope, vec2(0.0))) && depth - bias <= 1.0;
    if (softness <= 0.0) {
        if (horizontal) return texture(u_VsShipShadowCompare, vec4(uv, float(layer), depth - bias));
        return vs_shadowCompare(uv, layer, receiverXZ, depth, slope, bias, beside);
    }

    float blurGrowth = clamp(u_VsShipShadowBlurGrowth, 0.0, 0.5);
    if (blurGrowth <= 0.0) {
        float radius = min(8.0, softness);
        float sum = 0.0;
        for (int i = 0; i < 16; i++) {
            sum += vs_shadowDiskTap(vs_shadowDisk(i), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias, beside);
        }
        return sum / 16.0;
    }

    float maxSearch = min(8.0, softness + blurGrowth * depth * u_VsShipShadowHeight.y);
    float rNear = 8.0;
    float rFar = softness;
    bool foundNear = false;
    bool foundFar = false;

    // Center tap
    vs_checkBlocker(uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth,
        vec2(0.0), 0.0, beside, rNear, rFar, foundNear, foundFar);

    // Dense inner ring (4 cardinal + 4 diagonal) guarantees catching any edge/corner within softness
    float innerRadius = min(maxSearch, clamp(softness, 0.35, 1.0));
    // Fixed disk samples avoid aligned filter rows at a moving silhouette.
    for (int i = 0; i < 8; i++) {
        float angle = float(i) * 0.78539816;
        vs_shadowBlockerTap(vec2(cos(angle), sin(angle)), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, beside, rNear, rFar, foundNear, foundFar);
    }

    // Outer disk search up to maxSearch
    for (int i = 0; i < 16; i++) {
        vs_shadowBlockerTap(vs_shadowDisk(i), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, beside, rNear, rFar, foundNear, foundFar);
    }

    if (!foundFar) return 1.0;

    bool useNear = foundNear;
    bool useFar = !foundNear || rFar > rNear + 0.25;
    float sum = 0.0;
    for (int i = 0; i < 16; i++) {
        sum += vs_shadowRayTap(vs_shadowDisk(i), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth, beside);
    }
    return sum / 16.0;
}

float vs_shipSkyVisibility(vec3 worldPos, vec3 worldNormal) {
    vec3 pos = worldPos - u_VsShipShadowOrigin;
    float visibility = 0.0;
    float left = 1.0;
    // The finest map that holds the point, fading into the next one towards its edge; open sky past the last.
    for (int layer = 0; layer < 3 && left > 0.0; layer++) {
        vec4 map = u_VsShipShadowCascades[layer];
        vec2 offset = abs(pos.xz - map.xy);
        // Leave room for the filter before changing maps.
        float share = left * smoothstep(9.0, 17.0, map.z - max(offset.x, offset.y));
        if (share <= 0.0) continue;
        visibility += share * vs_shadowCascade(pos, worldNormal, layer);
        left -= share;
    }
    return visibility + left;
}

vec4 vs_shipShadowLight(sampler2D lightmap, vec2 lightCoord, vec3 worldPos, vec3 worldNormal) {
    vec4 skyLight = texture(lightmap, lightCoord);
    if (u_VsShipShadowStrength <= 0.0 || u_VsShipShadowMapEnabled == 0) return skyLight;
    float shadow = (1.0 - vs_shipSkyVisibility(worldPos, worldNormal)) * clamp(u_VsShipShadowStrength, 0.0, 1.0);
    if (shadow <= 0.0) return skyLight;
    vec4 blockLight = texture(lightmap, vec2(lightCoord.x, 1.0 / 32.0));
    return mix(skyLight, blockLight, shadow);
}
