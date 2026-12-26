uniform usamplerBuffer u_VsBiomeSections;
uniform usamplerBuffer u_VsBiomeLut;

const uint VS_IRIS_BIOME_CELLS_PER_RESOLVER = 256u;
const uint VS_IRIS_BIOME_SECTION_SIZE_INTS = 768u;

uint vs_irisBiomeLut(uint i) {
    return texelFetch(u_VsBiomeLut, int(i)).r;
}

uint vs_irisBiomeSection(uint i) {
    return texelFetch(u_VsBiomeSections, int(i)).r;
}

bool vs_irisNextBiomeLut(uint base, int coord, out uint next) {
    int start = int(vs_irisBiomeLut(base));
    int size = int(vs_irisBiomeLut(base + 1u));
    int index = coord - start;
    if (index < 0 || index >= size) return true;
    next = vs_irisBiomeLut(base + 2u + uint(index));
    return next == 0u;
}

bool vs_irisBiomeSectionIndex(ivec3 sectionPos, out uint index) {
    uint first;
    if (vs_irisNextBiomeLut(0u, sectionPos.y, first)) return true;

    uint second;
    if (vs_irisNextBiomeLut(first, sectionPos.x, second)) return true;

    uint sectionIndex;
    if (vs_irisNextBiomeLut(second, sectionPos.z, sectionIndex)) return true;

    index = sectionIndex - 1u;
    return false;
}

vec3 vs_irisBiomeColorAt(vec3 worldPos, int resolverIndex) {
    ivec3 blockPos = ivec3(floor(worldPos));
    ivec3 sectionPos = ivec3(floor(vec3(blockPos) / 16.0));

    uint sectionIndex;
    if (vs_irisBiomeSectionIndex(sectionPos, sectionIndex)) {
        return vec3(1.0);
    }

    int localX = blockPos.x - sectionPos.x * 16;
    int localZ = blockPos.z - sectionPos.z * 16;
    uint sampleIndex =
        sectionIndex * VS_IRIS_BIOME_SECTION_SIZE_INTS +
        uint(resolverIndex) * VS_IRIS_BIOME_CELLS_PER_RESOLVER +
        uint(localZ * 16 + localX);

    uint packedColor = vs_irisBiomeSection(sampleIndex);
    uint red = packedColor % 256u;
    uint green = (packedColor / 256u) % 256u;
    uint blue = (packedColor / 65536u) % 256u;
    return vec3(float(red), float(green), float(blue)) / 255.0;
}
