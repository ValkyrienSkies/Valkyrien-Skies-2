// Shared declarations for the VS dynamic-light compute passes.
//
// Every pass declares the same SSBO set at the same binding points; a pass that never touches a given
// buffer simply leaves that binding inactive, which costs nothing and keeps the Java-side binding
// table identical for all five programs.
//
// The PACKED section layout below must stay in sync with VsWorldFromShipLightStorage (and
// VsShipLightStorage, which uses the identical layout): 18^3 voxels per section, a solid bitmap
// followed by one light byte per voxel, low nibble = block light, high nibble = occluder strength.
//
// The WORKING layout is what the compute passes actually flood in: 16^3 core voxels per section, one
// uint each, no halo. Neighbours outside the core are reached through the LUT. Keeping the working
// values unpacked is what makes atomicMax legal during the stamp — a max over a byte-packed word is
// not a per-byte max.

const uint VS_BLOCKS_PER_SECTION = 18u * 18u * 18u;  // 5832
const uint VS_SOLID_SIZE_INTS    = 183u;             // ceil(5832 / 32)
const uint VS_LIGHT_START_INTS   = 183u;             // 732 bytes of solid bitmap
const uint VS_SECTION_SIZE_INTS  = 1641u;            // 183 + 5832/4
// The flood's own output sections carry two more planes after the light bytes: the world block light and the
// sky light that ships take away, in 16ths (see vs_light_world_seed.comp and vs_light_sky_column.comp).
// VS_SECTION_SIZE_INTS stays the world light storage's stride, which is what vs_worldSections is read with.
const uint VS_DEFICIT_START_INTS       = 1641u;
const uint VS_SKY_DEFICIT_START_INTS   = 3099u;      // 1641 + 5832/4
// Then ship hull coverage, a nibble per voxel (8 per int), for the samplers to weight their taps by.
const uint VS_COVERAGE_START_INTS      = 4557u;      // 3099 + 5832/4
const uint VS_SHIPS_START_INTS         = 5286u;      // 4557 + 5832/8
const uint VS_LOST_START_INTS          = 5298u;      // after the ships that can shade it (VsShipShade)
const uint VS_FLOOD_SECTION_SIZE_INTS  = 6027u;      // 5298 + 5832/8

const uint VS_CORE_VOXELS     = 4096u;               // 16^3
const uint VS_CORE_SOLID_INTS = 128u;                // 4096 / 32

// The working light buffers hold light in 1/16ths of a level, not whole levels.
//
// Whole levels make a seed all-or-nothing: a cell the emitter barely overlaps still receives FULL
// strength, so as a ship drifts sub-block the seed set flips cell by cell and the entire flood pattern
// jumps a whole cell at a time. That is the flicker a moving ship shows. In 16ths a seed can encode
// how far into the cell the emitter actually is, so the pattern slides instead of snapping, and the
// pack pass divides back down to the nibble the fragment shaders sample.
const uint VS_LIGHT_SCALE = 16u;

// Ship hull coverage, vs_occl: how much of each cell's volume ship hulls fill, in 64ths. vs_light_stamp.comp ADDS
// each voxel's trilinear overlap with the cell, so a cell's value is the hull volume inside it, exact for a hull that
// is only translated, and a hull can stand off the block grid by any amount and still read as filled where it is.
// It used to keep the largest single voxel's overlap instead: off the grid on all three axes no voxel overlaps a cell
// by more than an eighth, so the hull of a ship sitting there read as almost empty.
const uint VS_COVERAGE_FULL = 64u;

// vs_occl holds six ints per cell: the hull volume above, then the cell's sky mask (vs_light_stamp.comp), which of
// its 8x8 vertical sub-columns a ship's hull closes to the sky. Direct sky light needs the hull's footprint seen from
// above, and volume cannot give it: a tall hull overlapping a cell column by a quarter and a deck filling a quarter
// of one cell's height read the same, and only the second one shuts the sky out.
//
// Then two ints of fill, which of the cell's 4x4x4 parts are inside hull (bit x + 4z + 16y), and the ways light has into the
// cell that this leaves (vs_light_world_seed.comp): bit d for light from the neighbour at VS_STEPS[d].
//
// World and sky light go by those: through a cell for one level, as in vanilla, wherever there is a way past the hull,
// and not at all where there is none. So the shadow of a ship is the one its blocks would cast on the grid, moved. They
// used to pay for the hull volume in the cell, as ship light does below, and in the gap between a hull and the ground,
// where every cell is partly hull, the ground was black, block by block and changing with every bit the ship moved.
const uint VS_OCCL_STRIDE = 6u;
const uint VS_OCCL_FILL = 3u;
const uint VS_OCCL_WAYS = 5u;
const ivec3 VS_STEPS[6] = ivec3[6](ivec3(1, 0, 0), ivec3(-1, 0, 0), ivec3(0, 1, 0), ivec3(0, -1, 0),
                                   ivec3(0, 0, 1), ivec3(0, 0, -1));

// What crossing a cell costs a ship's own light, in 16ths of a level, for the hull volume in it: VS_COVERAGE_COST per 64th above
// VS_COVERAGE_FREE. Linear, so what light pays for going through a hull is the hull volume on its path. A one-block
// hull plate half a block off the grid fills two cells by half each, and must stop light all the same; a threshold
// ("only cells more than half filled are wall") let it through free, which is how another ship's hull failed to
// block a ship's light from reaching the world. Two half cells cost 2 * 24 * 6 = 288 here, past the 240 of a
// level-15 source, and one full cell costs 336.
//
// VS_COVERAGE_FREE is the trilinear skirt a turned hull leaves on the cells along its faces; light passing those
// cells is not taxed. A ship's own light is born against its hull (exit cells; vs_light_seed.comp), and a seed keeps
// its value whatever its cell holds, so only light that runs along a hull face, not away from it, pays anything.
const uint VS_COVERAGE_FREE = 8u;
const uint VS_COVERAGE_COST = 6u;

// Every working light value carries four channels, a byte each: SHIP light (bits 0-7), and, re-propagated with ship hulls in the
// way, WORLD block light (8-15, vs_light_world_seed.comp) and SKY light (16-23, vs_light_sky_column.comp); and ship light again
// as it would be with nothing in its way, FREE (24-31), which tells how much of it hulls and terrain keep from a place.
// Every value stays below 256, so no lane can borrow from or carry into another.
const uint VS_LANE_MASK = 0xFFu;
const uint VS_WORLD_LANE = 8u;
const uint VS_SKY_LANE = 16u;
const uint VS_FREE_LANE = 24u;

uint vs_laneSub(uint v, uint cost) {
    uvec4 lanes = (uvec4(v) >> uvec4(0u, VS_WORLD_LANE, VS_SKY_LANE, VS_FREE_LANE)) & VS_LANE_MASK;
    lanes -= min(lanes, uvec4(cost));
    return lanes.x | (lanes.y << VS_WORLD_LANE) | (lanes.z << VS_SKY_LANE) | (lanes.w << VS_FREE_LANE);
}

uint vs_laneMax(uint a, uint b) {
    uvec4 shift = uvec4(0u, VS_WORLD_LANE, VS_SKY_LANE, VS_FREE_LANE);
    uvec4 lanes = max((uvec4(a) >> shift) & VS_LANE_MASK, (uvec4(b) >> shift) & VS_LANE_MASK);
    return lanes.x | (lanes.y << VS_WORLD_LANE) | (lanes.z << VS_SKY_LANE) | (lanes.w << VS_FREE_LANE);
}

layout(std430, binding = 0) buffer VsLightSrc { uint vs_lightSrc[]; };
layout(std430, binding = 1) buffer VsLightDst { uint vs_lightDst[]; };
layout(std430, binding = 2) buffer VsOccl     { uint vs_occl[]; };
layout(std430, binding = 3) buffer VsSolid    { uint vs_solid[]; };
layout(std430, binding = 4) readonly buffer VsLut      { uint vs_lut[]; };
layout(std430, binding = 5) writeonly buffer VsSections { uint vs_sections[]; };
layout(std430, binding = 6) readonly buffer VsWorldLut      { uint vs_worldLut[]; };
layout(std430, binding = 7) readonly buffer VsWorldSections { uint vs_worldSections[]; };
// One entry per section live this frame: (arenaSlot, sectionX, sectionY, sectionZ). Then three more each: the ships that
// can shade it, as VsShipShade lists them.
layout(std430, binding = 8) readonly buffer VsSlotPos { ivec4 vs_slotPos[]; };
layout(std430, binding = 9) readonly buffer VsVoxels  { uvec2 vs_voxels[]; };

uint vs_coverage(uint vi) {
    return min(vs_occl[vi * VS_OCCL_STRIDE], VS_COVERAGE_FULL);
}

// Coverage as the 0-15 nibble the flood sections carry for the fragment samplers.
uint vs_coverageNibble(uint vi) {
    return (vs_coverage(vi) * 15u + VS_COVERAGE_FULL / 2u) / VS_COVERAGE_FULL;
}

uint vs_coverageCost(uint vi) {
    uint c = vs_coverage(vi);
    return c > VS_COVERAGE_FREE ? (c - VS_COVERAGE_FREE) * VS_COVERAGE_COST : 0u;
}

// ---------------------------------------------------------------------------
// LUT traversal. Same 3-level (Y -> X -> Z) coordinate-span walk as LightLut /
// vs_dynamic_light.glsl, just reading an SSBO instead of a buffer texture.
// ---------------------------------------------------------------------------

bool vs_nextLut(uint base, int coord, out uint next) {
    int start = int(vs_lut[base]);
    uint size = vs_lut[base + 1u];
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = vs_lut[base + 2u + uint(idx)];
    return false;
}

/** Arena slot for a section, or -1 when the section isn't tracked. */
int vs_findSection(ivec3 sectionPos) {
    uint first;
    if (vs_nextLut(0u, sectionPos.y, first) || first == 0u) return -1;
    uint second;
    if (vs_nextLut(first, sectionPos.x, second) || second == 0u) return -1;
    uint index;
    if (vs_nextLut(second, sectionPos.z, index) || index == 0u) return -1;
    return int(index) - 1;
}

bool vs_nextWorldLut(uint base, int coord, out uint next) {
    int start = int(vs_worldLut[base]);
    uint size = vs_worldLut[base + 1u];
    int idx = coord - start;
    if (idx < 0 || idx >= int(size)) return true;
    next = vs_worldLut[base + 2u + uint(idx)];
    return false;
}

int vs_findWorldSection(ivec3 sectionPos) {
    uint first;
    if (vs_nextWorldLut(0u, sectionPos.y, first) || first == 0u) return -1;
    uint second;
    if (vs_nextWorldLut(first, sectionPos.x, second) || second == 0u) return -1;
    uint index;
    if (vs_nextWorldLut(second, sectionPos.z, index) || index == 0u) return -1;
    return int(index) - 1;
}

// ---------------------------------------------------------------------------
// Working-buffer addressing
// ---------------------------------------------------------------------------

/** Core voxel index within a section: x fastest, then z, then y (mirrors the packed layout). */
uint vs_coreIndex(ivec3 c) {
    return uint(c.x) | (uint(c.z) << 4u) | (uint(c.y) << 8u);
}

ivec3 vs_coreCoords(uint v) {
    return ivec3(int(v & 15u), int((v >> 8u) & 15u), int((v >> 4u) & 15u));
}

/**
 * Index into the working light/occluder buffers for an absolute world block, or -1 when its section
 * isn't tracked. `>> 4` on a signed int is arithmetic and `& 15` is the positive remainder, so this
 * matches the Java `pos >> 4` / `pos & 15` split for negative coordinates too.
 */
int vs_voxelIndexAt(ivec3 worldBlock) {
    int slot = vs_findSection(worldBlock >> 4);
    if (slot < 0) return -1;
    return slot * int(VS_CORE_VOXELS) + int(vs_coreIndex(worldBlock & 15));
}

bool vs_isSolidAt(int voxelIndex) {
    uint slot = uint(voxelIndex) >> 12u;
    uint v = uint(voxelIndex) & (VS_CORE_VOXELS - 1u);
    return (vs_solid[slot * VS_CORE_SOLID_INTS + (v >> 5u)] & (1u << (v & 31u))) != 0u;
}

/**
 * Working-buffer index for one voxel of a section's PADDED 18^3 volume. Border voxels resolve into
 * the neighbouring section through the LUT; -1 when that neighbour isn't tracked.
 */
int vs_paddedVoxelIndex(ivec3 sectionPos, int slot, uint i) {
    int x = int(i % 18u);
    uint t = i / 18u;
    int z = int(t % 18u);
    int y = int(t / 18u);
    ivec3 c = ivec3(x - 1, y - 1, z - 1);
    if (all(greaterThanEqual(c, ivec3(0))) && all(lessThan(c, ivec3(16)))) {
        return slot * int(VS_CORE_VOXELS) + int(vs_coreIndex(c));
    }
    return vs_voxelIndexAt((sectionPos << 4) + c);
}

// Vanilla's light byte at a world block (block light low nibble, sky light high), from the world light storage.
// known is false when no tracked world section holds the block.
uint vs_vanillaLightByte(ivec3 worldBlock, out bool known) {
    int worldSlot = vs_findWorldSection(worldBlock >> 4);
    known = worldSlot >= 0;
    if (!known) return 0u;
    ivec3 c = (worldBlock & 15) + 1;
    uint byteOffset = uint(c.x + c.z * 18 + c.y * 324);
    uint word = vs_worldSections[uint(worldSlot) * VS_SECTION_SIZE_INTS + VS_LIGHT_START_INTS + (byteOffset >> 2u)];
    return (word >> ((byteOffset & 3u) << 3u)) & 0xFFu;
}

uint vs_vanillaSkyLight(ivec3 worldBlock, out bool known) {
    return vs_vanillaLightByte(worldBlock, known) >> 4u;
}

// Vanilla's block light at a world block, 0-15, from the world light storage (low nibble of its light byte).
// known is false when no tracked world section holds the block.
uint vs_vanillaBlockLight(ivec3 worldBlock, out bool known) {
    int worldSlot = vs_findWorldSection(worldBlock >> 4);
    known = worldSlot >= 0;
    if (!known) return 0u;
    ivec3 c = (worldBlock & 15) + 1;
    uint byteOffset = uint(c.x + c.z * 18 + c.y * 324);
    uint word = vs_worldSections[uint(worldSlot) * VS_SECTION_SIZE_INTS + VS_LIGHT_START_INTS + (byteOffset >> 2u)];
    return (word >> ((byteOffset & 3u) << 3u)) & 15u;
}
