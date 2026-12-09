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
float vs_shadowCompare(vec2 uv, int layer, vec2 receiverXZ, float depth, vec2 slope, float bias) {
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
        visible[i] = stored >= 1.0 || reference <= stored ? 1.0 : 0.0;
    }
    return mix(mix(visible.x, visible.y, weight.x), mix(visible.z, visible.w, weight.x), weight.y);
}

// Each tap below is written out rather than read from a table in a loop: a const vec2[] indexed in a
// loop is copied into local memory at the start of every fragment, filter or not.

// One disk-filter sample at offset `offset`, mirrored out of the receiver's face.
float vs_shadowDiskTap(vec2 offset, vec2 outward, vec2 uv, float radius, float invMapSpan, bool horizontal,
                       int layer, vec2 receiverXZ, float depth, vec2 slope, float bias) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    vec2 sampleUV = uv + offset * radius * invMapSpan;
    if (horizontal) return texture(u_VsShipShadowCompare, vec4(sampleUV, float(layer), depth - bias));
    return vs_shadowCompare(sampleUV, layer, receiverXZ, depth, slope, bias);
}

// One blocker tap at offset `offset`, mirrored out of the receiver's face, sampled at distance `dist`.
void vs_shadowBlockerTap(vec2 offset, vec2 outward, vec2 uv, int layer, bool hasBottomLayer, float invMapSpan,
                         float depth, vec2 slope, float bias, float softness, float blurGrowth, float dist,
                         inout float rNear, inout float rFar, inout bool foundNear, inout bool foundFar) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    vec2 tapOffset = offset * dist;
    vs_checkBlocker(uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth,
        tapOffset, length(tapOffset), rNear, rFar, foundNear, foundFar);
}

// One visibility ray at offset `offset`: the near radius first, then the far radius if the near ray is lit.
float vs_shadowRayTap(vec2 offset, vec2 outward, vec2 uv, int layer, bool horizontal, vec2 receiverXZ,
                      float depth, vec2 slope, float bias, float rNear, float rFar, bool useNear, bool useFar,
                      float invMapSpan, float softness, float blurGrowth) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    float rayVis = 1.0;
    if (useNear) {
        vec2 nearUV = uv + offset * rNear * invMapSpan;
        rayVis = horizontal
            ? texture(u_VsShipShadowCompare, vec4(nearUV, float(layer), depth - bias))
            : vs_shadowCompare(nearUV, layer, receiverXZ, depth, slope, bias);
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
            float farVis = vs_shadowCompare(farUV, layer, receiverXZ, depth, slope, bias + farDepthShift);
            rayVis = min(rayVis, farVis);
        }
    }
    return rayVis;
}

void vs_checkBlocker(vec2 uv, int layer, bool hasBottomLayer, float invMapSpan,
    float depth, vec2 slope, float bias, float softness, float blurGrowth,
    vec2 tapOffset, float tapDist,
    inout float rNear, inout float rFar, inout bool foundNear, inout bool foundFar) {
    vec2 sampleUV = uv + tapOffset * invMapSpan;
    float refDepth = depth + dot(slope, tapOffset) - bias;
    if (refDepth <= 0.0) return;
    float dTop = texture(u_VsShipShadowMap, vec3(sampleUV, float(layer))).r;
    if (dTop < refDepth) {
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
    // A horizontal plane uses one filtered depth comparison for all four texels.
    bool horizontal = all(equal(slope, vec2(0.0))) && depth - bias <= 1.0;
    if (softness <= 0.0) {
        if (horizontal) return texture(u_VsShipShadowCompare, vec4(uv, float(layer), depth - bias));
        return vs_shadowCompare(uv, layer, receiverXZ, depth, slope, bias);
    }
    vec2 outward = vec2(0.0);
    float outwardLen = length(normal.xz);
    if (abs(normal.y) < 0.5 && outwardLen > 0.0) outward = normal.xz / outwardLen;

    float blurGrowth = clamp(u_VsShipShadowBlurGrowth, 0.0, 0.5);
    if (blurGrowth <= 0.0) {
        float radius = min(8.0, softness);
        float sum = 0.0;
    sum += vs_shadowDiskTap(vec2(0.17677670, 0.00000000), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.22577219, 0.20682582), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.03455805, -0.39377118), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.28457122, 0.37117276), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.52222319, -0.09237393), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.49469539, -0.31468471), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.16546593, 0.61552500), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.31556147, -0.60759440), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.68464216, 0.25003022), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.71225609, 0.29400896), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.34335450, -0.73372862), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.25373024, 0.80893199), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.76474589, -0.44318588), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.89713398, -0.19723239), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.54750690, 0.77877223), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.12648677, -0.97608970), outward, uv, radius, invMapSpan, horizontal, layer, receiverXZ, depth, slope, bias);
        return sum / 16.0;
    }

    bool hasBottomLayer = textureSize(u_VsShipShadowMap, 0).z >= 6;
    float maxSearch = min(8.0, softness + blurGrowth * depth * u_VsShipShadowHeight.y);
    float rNear = 8.0;
    float rFar = softness;
    bool foundNear = false;
    bool foundFar = false;

    // Center tap
    vs_checkBlocker(uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth,
        vec2(0.0), 0.0, rNear, rFar, foundNear, foundFar);

    // Dense inner ring (4 cardinal + 4 diagonal) guarantees catching any edge/corner within softness
    float innerRadius = min(maxSearch, clamp(softness, 0.35, 1.0));
    // Fixed disk samples avoid aligned filter rows at a moving silhouette.
    vs_shadowBlockerTap(vec2(1.0, 0.0), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-1.0, 0.0), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.0, 1.0), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.0, -1.0), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.70710678, 0.70710678), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.70710678, 0.70710678), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.70710678, -0.70710678), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.70710678, -0.70710678), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, innerRadius, rNear, rFar, foundNear, foundFar);

    // Outer disk search up to maxSearch
    vs_shadowBlockerTap(vec2(0.17677670, 0.00000000), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.22577219, 0.20682582), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.03455805, -0.39377118), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.28457122, 0.37117276), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.52222319, -0.09237393), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.49469539, -0.31468471), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.16546593, 0.61552500), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.31556147, -0.60759440), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.68464216, 0.25003022), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.71225609, 0.29400896), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.34335450, -0.73372862), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.25373024, 0.80893199), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.76474589, -0.44318588), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(0.89713398, -0.19723239), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.54750690, 0.77877223), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);
    vs_shadowBlockerTap(vec2(-0.12648677, -0.97608970), outward, uv, layer, hasBottomLayer, invMapSpan, depth, slope, bias, softness, blurGrowth, maxSearch, rNear, rFar, foundNear, foundFar);

    if (!foundFar) return 1.0;

    bool useNear = foundNear;
    bool useFar = !foundNear || rFar > rNear + 0.25;
    float sum = 0.0;
    sum += vs_shadowRayTap(vec2(0.17677670, 0.00000000), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.22577219, 0.20682582), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.03455805, -0.39377118), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.28457122, 0.37117276), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.52222319, -0.09237393), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.49469539, -0.31468471), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.16546593, 0.61552500), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.31556147, -0.60759440), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.68464216, 0.25003022), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.71225609, 0.29400896), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.34335450, -0.73372862), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.25373024, 0.80893199), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.76474589, -0.44318588), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(0.89713398, -0.19723239), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.54750690, 0.77877223), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    sum += vs_shadowRayTap(vec2(-0.12648677, -0.97608970), outward, uv, layer, horizontal, receiverXZ, depth, slope, bias, rNear, rFar, useNear, useFar, invMapSpan, softness, blurGrowth);
    return sum / 16.0;
}

float vs_shipSkyVisibility(vec3 worldPos, vec3 worldNormal) {
    vec3 pos = worldPos - u_VsShipShadowOrigin;
    for (int layer = 0; layer < 3; layer++) {
        vec4 map = u_VsShipShadowCascades[layer];
        vec2 offset = abs(pos.xz - map.xy);
        float edge = map.z - max(offset.x, offset.y);
        // Leave room for the filter before changing maps.
        if (edge <= 9.0) continue;
        float visibility = vs_shadowCascade(pos, worldNormal, layer);
        if (edge >= 17.0) return visibility;
        float next = layer < 2 ? vs_shadowCascade(pos, worldNormal, layer + 1) : 1.0;
        return mix(next, visibility, smoothstep(9.0, 17.0, edge));
    }
    return 1.0;
}

vec4 vs_shipShadowLight(sampler2D lightmap, vec2 lightCoord, vec3 worldPos, vec3 worldNormal) {
    vec4 skyLight = texture(lightmap, lightCoord);
    if (u_VsShipShadowStrength <= 0.0 || u_VsShipShadowMapEnabled == 0) return skyLight;
    float shadow = (1.0 - vs_shipSkyVisibility(worldPos, worldNormal)) * clamp(u_VsShipShadowStrength, 0.0, 1.0);
    if (shadow <= 0.0) return skyLight;
    vec4 blockLight = texture(lightmap, vec2(lightCoord.x, 1.0 / 32.0));
    return mix(skyLight, blockLight, shadow);
}
