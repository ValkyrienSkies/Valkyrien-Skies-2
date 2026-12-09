uniform usamplerBuffer u_VsLightSections;
uniform usamplerBuffer u_VsLightLut;

const uint VS_IRIS_LIGHT_SECTION_SIZE_INTS = 1641u;
const uint VS_IRIS_LIGHT_START_INTS = 183u;

bool vs_irisLightNextLut(uint base, int coord, out uint next) {
    int start = int(texelFetch(u_VsLightLut, int(base)).r);
    uint size = texelFetch(u_VsLightLut, int(base) + 1).r;
    int index = coord - start;
    if (index < 0 || index >= int(size)) return false;
    next = texelFetch(
        u_VsLightLut,
        int(base + 2u + uint(index))
    ).r;
    return true;
}

bool vs_irisLightSection(
    ivec3 sectionPos,
    out uint sectionOffset
) {
    uint first;
    if (!vs_irisLightNextLut(0u, sectionPos.y, first) ||
        first == 0u) return false;

    uint second;
    if (!vs_irisLightNextLut(first, sectionPos.x, second) ||
        second == 0u) return false;

    uint sectionIndex;
    if (!vs_irisLightNextLut(second, sectionPos.z, sectionIndex) ||
        sectionIndex == 0u) return false;

    sectionOffset =
        (sectionIndex - 1u) * VS_IRIS_LIGHT_SECTION_SIZE_INTS;
    return true;
}

bool vs_irisWorldLightAt(vec3 worldPos, out ivec2 lightCoord) {
    ivec3 blockPos = ivec3(floor(worldPos));
    ivec3 sectionPos = ivec3(
        floor(vec3(blockPos) / 16.0)
    );

    uint sectionOffset;
    if (!vs_irisLightSection(sectionPos, sectionOffset)) {
        return false;
    }

    ivec3 local = blockPos - sectionPos * 16 + ivec3(1);
    uint byteOffset = uint(
        local.x + 18 * local.z + 18 * 18 * local.y
    );
    uint packedWord = texelFetch(
        u_VsLightSections,
        int(
            sectionOffset +
            VS_IRIS_LIGHT_START_INTS +
            (byteOffset >> 2u)
        )
    ).r;
    uint packedLight =
        (packedWord >> ((byteOffset & 3u) << 3u)) & 0xFFu;

    lightCoord = ivec2(
        int(packedLight & 15u),
        int((packedLight >> 4u) & 15u)
    );
    return true;
}

// World light at a vertex of a ship face, in levels: the 8 blocks around the point half a block out of the face,
// trilinearly weighted. Vertices sit on block corners, where a single floor() would pick a block at the mercy of
// float noise in the ship's transform and flicker; this is continuous in the position. False when no block of
// the 8 is in a tracked section.
bool vs_irisWorldLightSmooth(vec3 worldPos, vec3 normal, out vec2 light) {
    vec3 p = worldPos + normal * 0.5 - 0.5;
    vec3 base = floor(p);
    vec3 f = p - base;
    vec2 sum = vec2(0.0);
    float weight = 0.0;
    for (int i = 0; i < 8; i++) {
        vec3 corner = vec3(float(i & 1), float((i >> 1) & 1), float((i >> 2) & 1));
        vec3 w3 = mix(1.0 - f, f, corner);
        float w = w3.x * w3.y * w3.z;
        ivec2 sampled;
        if (w > 0.0 && vs_irisWorldLightAt(base + corner + 0.5, sampled)) {
            sum += vec2(sampled) * w;
            weight += w;
        }
    }
    if (weight <= 0.0) return false;
    light = sum / weight;
    return true;
}
