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

// One sample of vs_shadowCascade's disk filter at disk offset `offset`, mirrored out of the receiver's face.
float vs_shadowDiskTap(vec2 offset, vec2 outward, vec2 uv, float radius, float mapSize, bool horizontal, int layer,
                       vec2 receiverXZ, float depth, vec2 slope, float bias) {
    float behind = dot(offset, outward);
    if (behind < 0.0) offset -= 2.0 * behind * outward;
    vec2 sampleUV = uv + offset * radius / (2.0 * mapSize);
    if (horizontal) return texture(u_VsShipShadowCompare, vec4(sampleUV, float(layer), depth - bias));
    return vs_shadowCompare(sampleUV, layer, receiverXZ, depth, slope, bias);
}

float vs_shadowCascade(vec3 pos, vec3 normal, int layer) {
    vec4 map = u_VsShipShadowCascades[layer];
    float texelSize = 2.0 * map.z / float(textureSize(u_VsShipShadowMap, 0).x);
    vec2 receiverXZ = pos.xz + normal.xz * (2.0 * texelSize);
    vec2 uv = (receiverXZ - map.xy) / (2.0 * map.z) + 0.5;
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
    float separation = 0.0;
    if (u_VsShipShadowBlurGrowth > 0.0) {
        float blocker = texture(u_VsShipShadowMap, vec3(uv, float(layer))).r;
        if (blocker < 1.0) separation = max(0.0, (depth - blocker) * u_VsShipShadowHeight.y);
    }
    float radius = min(8.0, softness + clamp(u_VsShipShadowBlurGrowth, 0.0, 0.5) * separation);
    vec2 outward = vec2(0.0);
    float outwardLen = length(normal.xz);
    if (abs(normal.y) < 0.5 && outwardLen > 0.0) outward = normal.xz / outwardLen;
    // Fixed disk samples avoid aligned filter rows at a moving silhouette. Each one written out: a table of them
    // read in a loop is copied into local memory at the start of every fragment, filter or not.
    float sum = 0.0;
    sum += vs_shadowDiskTap(vec2(0.17677670, 0.00000000), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.22577219, 0.20682582), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.03455805, -0.39377118), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.28457122, 0.37117276), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.52222319, -0.09237393), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.49469539, -0.31468471), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.16546593, 0.61552500), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.31556147, -0.60759440), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.68464216, 0.25003022), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.71225609, 0.29400896), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.34335450, -0.73372862), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.25373024, 0.80893199), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.76474589, -0.44318588), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(0.89713398, -0.19723239), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.54750690, 0.77877223), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
    sum += vs_shadowDiskTap(vec2(-0.12648677, -0.97608970), outward, uv, radius, map.z, horizontal, layer, receiverXZ, depth, slope, bias);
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
