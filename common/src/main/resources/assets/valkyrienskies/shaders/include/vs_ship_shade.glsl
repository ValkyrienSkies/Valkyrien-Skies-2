// ===== Ships' own light =====================================================================================
// The sky light a ship takes away and the light its lamps give, from boxes of each ship's own (VsShipShade,
// compute/vs_shade_*.comp), on the ship's own block grid. The world's flood has both on the world's grid, where they are a
// little different in every place the ship can be: they crept as it moved. From its own boxes a ship's light is the same
// wherever it is, to the pixel.
//
// The boxes know one ship and nothing else. The flood has the say where something else is in the way: terrain that shuts the
// light off, a second ship.
//
// The work is split so that nothing that shows is tied to the corners of the surface, which stand still while the ship moves:
//   * the vertex stage (VS_SHADE_VERTEX) finds the ships that matter for its triangles, where they are, and how far the flood
//     has to be asked, which only blends one into the other;
//   * the fragment stage reads the light at its own point, eight corners of a box. It asks the flood only where a vertex says so.
// Import after vs_flood_sections.glsl.
const uint VSF_LOST_START_INTS = 5286u;

vec3 vsf_turn(vec4 q, vec3 v) {
    return v + 2.0 * cross(q.xyz, cross(q.xyz, v) + q.w * v);
}

// The average, in levels, of the eight corners around p in a box of dims cells, of plane bytes starting at word `data`; less than
// 0 where none of them has a cell that is not hull.
float vsf_boxLight(int data, ivec3 dims, vec3 p) {
    ivec3 corner = clamp(ivec3(p), ivec3(0), dims - 1);
    vec3 f = p - vec3(corner);
    ivec2 stride = ivec2((dims.x + 1) * (dims.z + 1), dims.x + 1);
    int first = corner.x + stride.y * corner.z + stride.x * corner.y;
    float acc = 0.0, weight = 0.0;
    #define VSF_BOX_ROW(iy, iz, wyz) { \
        int k = first + (iy) * stride.x + (iz) * stride.y; \
        uint bytes = texelFetch(u_VsWorldFromShipSections, data + (k >> 2)).r >> uint((k & 3) << 3); \
        if ((k & 3) == 3) bytes = (bytes & 0xFFu) | (texelFetch(u_VsWorldFromShipSections, data + (k >> 2) + 1).r << 8u); \
        vec2 light = vec2(float(bytes & 0xFFu), float((bytes >> 8u) & 0xFFu)); \
        vec2 w = vec2(1.0 - f.x, f.x) * (wyz) * vec2(lessThan(light, vec2(254.5))); \
        acc += dot(w, light); \
        weight += w.x + w.y; \
    }
    VSF_BOX_ROW(0, 0, (1.0 - f.y) * (1.0 - f.z))
    VSF_BOX_ROW(0, 1, (1.0 - f.y) * f.z)
    VSF_BOX_ROW(1, 0, f.y * (1.0 - f.z))
    VSF_BOX_ROW(1, 1, f.y * f.z)
    return weight > 0.0 ? acc / (weight * 16.0) : -1.0;
}

// Where the line from p straight up, along `up`, first meets the box [lo, hi]: how far along it, 0 inside, less than 0 when
// it does not.
float vsf_upInto(vec3 p, vec3 up, vec3 lo, vec3 hi) {
    if (all(greaterThanEqual(p, lo)) && all(lessThanEqual(p, hi))) return 0.0;
    up = mix(up, vec3(1.0e-7), lessThan(abs(up), vec3(1.0e-7)));
    vec3 a = (lo - p) / up, b = (hi - p) / up;
    vec3 enter = min(a, b), leave = max(a, b);
    float t = max(enter.x, max(enter.y, enter.z));
    return t < 0.0 || t >= min(leave.x, min(leave.y, leave.z)) ? -1.0 : t;
}

uint vsf_shipWord(int at) { return texelFetch(u_VsWorldFromShipSections, at).r; }
float vsf_shipFloat(int at) { return uintBitsToFloat(vsf_shipWord(at)); }

// A ship's record, as VsShipShade writes it (RECORD_INTS). Its shade and its lamps are looked up apart, each with what of
// this it needs.
struct VsfShip {
    vec4 turn;       // with .move and .scale takes a point from .origin to its box's cells
    vec3 move;
    float scale;
    ivec3 dims;      // the size of the shade's box
    int reach;       // how many cells the lamps' box is wider than the ship on every side, 0 for no lamps
    ivec3 origin;
    float strength;  // how much of its light and shade there is: less than 1 on the way to being too far off to be worth it
};
struct VsfMap {
    int shade;       // where in the section buffer the shade's box starts
    int map;         // and the map of its shadow, for all that is below it (compute/vs_shade_flat.comp)
    ivec2 size;      // of the map
    int nearest;     // which of the ship's axes the world's up is nearest to
    vec3 up;         // the world's up in its axes that its shade is for, which a tilting ship is a few frames ahead of
};

VsfShip vsf_ship(int at) {
    VsfShip ship;
    ship.turn = vec4(vsf_shipFloat(at), vsf_shipFloat(at + 1), vsf_shipFloat(at + 2), vsf_shipFloat(at + 3));
    ship.move = vec3(vsf_shipFloat(at + 4), vsf_shipFloat(at + 5), vsf_shipFloat(at + 6));
    ship.scale = vsf_shipFloat(at + 7);
    uint xy = vsf_shipWord(at + 8), z = vsf_shipWord(at + 9);
    ship.dims = ivec3(xy & 0xFFFFu, xy >> 16u, z & 0xFFFFu);
    ship.reach = int((z >> 16u) & 0xFFu);
    ship.origin = ivec3(vsf_shipWord(at + 11), vsf_shipWord(at + 12), vsf_shipWord(at + 13));
    ship.strength = vsf_shipFloat(at + 15);
    return ship;
}
VsfMap vsf_map(int at) {
    VsfMap map;
    uint size = vsf_shipWord(at + 14);
    map.size = ivec2(size & 0xFFFFu, size >> 16u);
    map.nearest = int(vsf_shipWord(at + 9) >> 24u);
    map.shade = int(vsf_shipWord(at + 10));
    map.map = int(vsf_shipWord(at + 23));
    map.up = vec3(vsf_shipFloat(at + 19), vsf_shipFloat(at + 20), vsf_shipFloat(at + 21));
    return map;
}
// Where its lamps' box starts, 0 while that is not worked out.
int vsf_lamps(int at) { return int(vsf_shipWord(at + 22)); }
// Only the vertex stage looks at these.
int vsf_shipIndex(int at) { return int(vsf_shipWord(at + 16)); }
bool vsf_shipAlone(int at) { return vsf_shipWord(at + 17) != 0u; }
float vsf_shipFlooded(int at) { return vsf_shipFloat(at + 18); }

// Half a block out of a face at rel, from renderOrigin, in the ship's box's cells.
vec3 vsf_inBox(VsfShip ship, vec3 rel, ivec3 renderOrigin, vec3 normal) {
    return vsf_turn(ship.turn, rel + vec3(renderOrigin - ship.origin) + normal * 0.5) * ship.scale + ship.move;
}

int vsf_boxWords(ivec3 dims) {
    return ((dims.x + 1) * (dims.y + 1) * (dims.z + 1) + 3) >> 2;
}
// The lamps' box has a second plane behind the first, what the ship's own hull keeps of their light, and behind that
// the most light near each 4 by 4 by 4 of its cells (compute/vs_lamp_coarse.comp).
vec3 vsf_lampPoint(VsfShip ship, vec3 p) { return p + float(ship.reach) - 1.0; }
ivec3 vsf_lampDims(VsfShip ship) { return ship.dims - 2 + 2 * ship.reach; }

// Whether there is any lamplight of the ship within 1.5 cells of q, a point of the lamps' box or just outside it.
bool vsf_anyLampsNear(int lamps, ivec3 dims, vec3 q) {
    ivec3 blocks = (dims >> 2) + 1;
    ivec3 c = clamp(ivec3(floor(q * 0.25)), ivec3(0), blocks - 1);
    int k = c.x + blocks.x * (c.z + blocks.z * c.y);
    return ((vsf_shipWord(lamps + 2 * vsf_boxWords(dims) + (k >> 2)) >> uint((k & 3) << 3)) & 0xFFu) != 0u;
}

// The shade on the map straight under p, in levels. up: the world's up in the ship's axes.
float vsf_mapShade(VsfShip ship, VsfMap map, vec3 p) {
    // Two of the ship's axes laid level, and evened out so that they are square to one another. VsShipShade.layFlat has the same.
    int near = map.nearest;
    vec3 up = map.up;
    vec3 a = -up * up[(near + 1) % 3], b = -up * up[(near + 2) % 3];
    a[(near + 1) % 3] += 1.0;
    b[(near + 2) % 3] += 1.0;
    a = normalize(a);
    b = normalize(b);
    vec3 sum = normalize(a + b), diff = normalize(a - b);
    p -= 0.5 * vec3(ship.dims);
    vec2 at = vec2(dot(p, sum + diff), dot(p, sum - diff)) * 0.70710678 + 0.5 * vec2(map.size);
    if (any(lessThan(at, vec2(0.0))) || any(greaterThanEqual(at, vec2(map.size)))) return 0.0;
    ivec2 c = ivec2(at);
    vec2 f = at - vec2(c);
    int data = map.map;
    vec2 row[2];
    for (int i = 0; i < 2; i++) {
        int k = c.x + (map.size.x + 1) * (c.y + i);
        uint bytes = texelFetch(u_VsWorldFromShipSections, data + (k >> 2)).r >> uint((k & 3) << 3);
        if ((k & 3) == 3) bytes = (bytes & 0xFFu) | (texelFetch(u_VsWorldFromShipSections, data + (k >> 2) + 1).r << 8u);
        row[i] = vec2(float(bytes & 0xFFu), float((bytes >> 8u) & 0xFFu));
    }
    vec2 across = mix(row[0], row[1], f.y);
    return mix(across.x, across.y, f.x) * (1.0 / 16.0);
}

// The sky light one ship takes away at p, a point in its box's cells, in levels. In the box it is the box's, below it the map's, and
// from the one to the other over the first blocks.
float vsf_boxShade(VsfShip ship, VsfMap map, vec3 p) {
    vec3 size = vec3(ship.dims);
    float t = vsf_upInto(p, map.up, vec3(0.0), size);
    float below = clamp(t * 0.5, 0.0, 1.0);
    if (t < 0.0) {
        if (dot(p - 0.5 * size, map.up) >= 0.0) return 0.0;
        below = 1.0;
    }
    // Each called in one place: the driver takes a function's time for every one.
    float shade = below > 0.0 ? vsf_mapShade(ship, map, p) : 0.0;
    if (below < 1.0) {
        float inBox = vsf_boxLight(map.shade, ship.dims, clamp(p + map.up * t, vec3(0.0), size));
        shade = mix(inBox < 0.0 ? 15.0 : inBox, shade, below);
    }
    return shade * ship.strength;
}

float vsf_boxLamps(VsfShip ship, int lamps, vec3 p) {
    ivec3 dims = vsf_lampDims(ship);
    p = vsf_lampPoint(ship, p);
    if (any(lessThan(p, vec3(0.0))) || any(greaterThan(p, vec3(dims)))) return 0.0;
    return max(vsf_boxLight(lamps, dims, p), 0.0) * ship.strength;
}

// The ships that can matter anywhere in a column of 8 by 8 blocks of the world, however high or low: where their list starts,
// 0 for none, and where the records are (.y). The list is how many entries there are, then two words for each:
//   what it is of: the number of a record, 16 bits; which blocks of the column it matters in, the first and last along x
//     and z, 3 bits each; and VSF_OF_LAMPS for the light of its lamps, else it is of its shade, or all of a ship without boxes
//   the blocks up y it matters in, the lowest in the low half
// VsShipShade.writeColumns.
const uint VSF_OF_LAMPS = 1u << 28u;
const int VSF_COLUMN_SHIFT = 3;
const int VSF_RECORD_INTS = 24;

ivec2 vsf_column(ivec2 block) {
    ivec2 column = block >> VSF_COLUMN_SHIFT;
    // The last ints of the buffer say where the table of columns is.
    int table = int(vsf_shipWord(textureSize(u_VsWorldFromShipSections) - 4));
    if (table == 0) return ivec2(0);
    int x = column.x - int(vsf_shipWord(table));
    if (x < 0 || x >= int(vsf_shipWord(table + 1))) return ivec2(0);
    int row = int(vsf_shipWord(table + 3 + x));
    if (row == 0) return ivec2(0);
    int z = column.y - int(vsf_shipWord(row));
    if (z < 0 || z >= int(vsf_shipWord(row + 1))) return ivec2(0);
    return ivec2(vsf_shipWord(row + 2 + z), vsf_shipWord(table + 2));
}

bool vsf_reaches(uint entry, uint heights, ivec3 block) {
    ivec2 at = block.xz & ((1 << VSF_COLUMN_SHIFT) - 1);
    ivec2 low = ivec2(entry >> 16u, entry >> 22u) & 7, high = ivec2(entry >> 19u, entry >> 25u) & 7;
    return all(greaterThanEqual(at, low)) && all(lessThanEqual(at, high))
        && block.y >= int(heights << 16u) >> 16 && block.y <= int(heights) >> 16;
}

// 0 when neither the boxes nor the flood could be produced this frame; then ships take no light away and give none, rather than what
// a grid nothing refreshed has. -1: the boxes only, no flood. 1, or in a ship's program 2 when some ship gives off light: both.
uniform int u_VsFloodGridValid;

const uint VSF_LIST = 0x0FFFFFFFu;
const uint VSF_BLOCK_LIGHT = 1u << 28u;  // ships take away some of the world's block light near here
const uint VSF_GROUPED = 1u << 29u;      // the list is longer than 32: a bit is for as many of it as it takes

// How many of a list of `count` entries there are to a bit.
int vsf_shipsPerBit(int count) { return (count + 31) >> 5; }

#ifdef VS_SHADE_VERTEX
// The ships that matter here. .x: where the column's list of them is, 28 bits, and the flags above. .y: which of the list, a bit
// each. .z: the record of the ship being drawn, whose lamps do not count, or 0. .w: where the records are. All of the
// ships that matter, not the first few: beside a triangle that had others of them it was a dark tooth in a light hull.
// The rest is in the buffer: a varying costs every triangle on screen, and all that is in the records came over in seven of
// them once, at a quarter of the time a fleet took.
// VS_SHADE_NO_VARYINGS: for a program that has no room for any and lights its vertices; both halves are the vertex stage's then.
#ifdef VS_SHADE_NO_VARYINGS
uvec4 v_VsShadeShips;
#else
flat out uvec4 v_VsShadeShips;
#endif
// How far to go by the flood instead: for the sky (.x), for lamps (.y). .z: how much of what the flood says counts at all,
// less than 1 only by ships that are too far off for the flood (VsGpuLightFlood), or on their way there. An includer short of
// varyings declares it itself, before this, and defines VS_SHADE_FLOOD_DECLARED.
#ifndef VS_SHADE_FLOOD_DECLARED
#ifdef VS_SHADE_NO_VARYINGS
vec3 v_VsShadeFlood;
#else
out vec3 v_VsShadeFlood;
#endif
#endif

// What the flood lost of ships' light to anything in its way, hulls and terrain, at a point, in levels.
float vsf_lostTrilinear(vec3 worldPos) {
    vec3 p = worldPos - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    float acc = 0.0, weight = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 step = ivec3(i & 1, (i >> 1) & 1, (i >> 2) & 1);
        vec3 w3 = mix(vec3(1.0) - f, f, vec3(step));
        float w = w3.x * w3.y * w3.z;
        uint offset;
        if (w <= 0.0 || !vsf_section((base + step) >> 4, offset)) continue;
        ivec3 cell = ((base + step) & 15) + 1;
        if (vsf_solidAt(offset, cell)) continue;
        uint k = uint(cell.x) + uint(cell.z) * 18u + uint(cell.y) * 324u;
        acc += w * float((vsf_shipWord(int(offset + VSF_LOST_START_INTS + (k >> 3u))) >> ((k & 7u) << 2u)) & 15u);
        weight += w;
    }
    return weight > 0.0 ? acc / weight : 0.0;
}

// Whether ships take any of the world's block light in the layer of cells that the triangles of a vertex read theirs from. cell: the
// one half a block out of the face, in the section at offset.
bool vsf_anyBlockDeficit(uint offset, ivec3 cell, vec3 worldPos, vec3 normal) {
    vec3 a = abs(normal);
    int axis = a.x >= a.y && a.x >= a.z ? 0 : (a.y >= a.z ? 1 : 2);
    // The section's border of one cell is as far as this looks past it.
    ivec3 low = clamp(ivec3(floor(worldPos + normal * 0.5 - 1.5)) - (cell >> 4) * 16 + 1, ivec3(0), ivec3(14));
    low[axis] = (cell[axis] & 15) + 1;
    uint any = 0u;
    for (int i = 0; i < 4; i++) {
        // Four cells along x at a time, but for a face across it.
        ivec3 c = low;
        if (axis == 2) c.y += i;
        else c.z += i;
        for (int j = 0; j < (axis == 0 ? 4 : 1); j++) {
            uint k = uint(c.x) + uint(c.z) * 18u + uint(c.y + j) * 324u;
            int at = int(offset + VSF_DEFICIT_START_INTS + (k >> 2u));
            uint shift = (k & 3u) << 3u;
            uint row = vsf_shipWord(at) >> shift;
            if (axis == 0) row &= 0xFFu;
            else if (shift != 0u) row |= vsf_shipWord(at + 1) << (32u - shift);
            any |= row;
        }
    }
    return any != 0u;
}

// rel: the vertex from renderOrigin. vanilla: the world's own sky light here, in levels. selfShip: the ship being drawn, whose lamps
// are baked into it, or -1 for the world. An includer defines VSF_DEFICIT_AT(worldPos, normal), what the flood takes away there.
void vsf_emitShade(vec3 rel, ivec3 renderOrigin, vec3 normal, float vanilla, int selfShip) {
    v_VsShadeShips = uvec4(0u);
    v_VsShadeFlood.xyz = vec3(0.0, 0.0, 1.0);
    if (u_VsFloodGridValid == 0) return;
    vec3 out_ = rel + normal * 0.5;
    ivec3 cell = ivec3(floor(out_)) + renderOrigin;
    ivec2 column = vsf_column(cell.xz);
    int list = column.x;
    if (list == 0) return;
    int count = int(vsf_shipWord(list));
    int perBit = vsf_shipsPerBit(count);
    v_VsShadeShips.x = uint(list) | (perBit > 1 ? VSF_GROUPED : 0u);
    v_VsShadeShips.w = uint(column.y);

    // A triangle's points are within 1.5 of each of its corners, so a ship that can matter to one of them does for all three
    // when each looks that much further.
    const float REACH = 1.5;
    int ships = 0, last = -1;
    float shade = -1.0, lampsMost = 0.0, lampsLost = 0.0, only = 0.0, trust = 1.0;
    bool lit = false, alone = true;
    for (int i = 0; i < count; i++) {
        uint entry = vsf_shipWord(list + 1 + 2 * i);
        if (!vsf_reaches(entry, vsf_shipWord(list + 2 + 2 * i), cell)) continue;
        int record = column.y + int(entry & 0xFFFFu) * VSF_RECORD_INTS;
        VsfShip ship = vsf_ship(record);
        alone = alone && vsf_shipAlone(record);
        float flooded = vsf_shipFlooded(record);
        uint size = vsf_shipWord(record + 14);
        bool ofLamps = (entry & VSF_OF_LAMPS) != 0u;
        if (!ofLamps && size == 0u) {
            // Cut by a portal, and without boxes: .dims is its size in the world. From there, .move and .dims, out: how far
            // light goes, less at the end of that, where there is little left of it.
            vec3 p = out_ + vec3(renderOrigin - ship.origin) - ship.move;
            vec3 gap = max(max(-p, p - vec3(ship.dims)), vec3(0.0));
            only = max(only, 1.0 - smoothstep(11.0, 15.0, length(gap)));
            trust = min(trust, flooded);
            ships++;
            continue;
        }
        vec3 p = vsf_inBox(ship, rel, renderOrigin, normal);
        float reach = REACH * ship.scale;
        if (flooded < 1.0) {
            // The flood does not know this ship, or is about to forget it, and says nothing where it matters. From there on
            // it comes back in gradually. Where this ship's shade falls far below it, that is to the sides.
            vec3 high = vec3(ship.dims), up = vsf_map(record).up;
            float t = vsf_upInto(p, up, vec3(0.0), high);
            vec3 to = p + up * max(t, 0.0);
            vec3 gap = max(max(-to, to - high), vec3(0.0));
            // Beside a level ship's column the way up misses: what counts is how far it is off to the side.
            if (dot(p - 0.5 * high, up) < 0.0) gap -= up * dot(gap, up);
            trust = min(trust, mix(flooded, 1.0, smoothstep(10.0, 15.0, length(gap) / ship.scale)));
        }
        if (ofLamps) {
            if (vsf_shipIndex(record) == selfShip) {
                v_VsShadeShips.z = uint(record);
                continue;
            }
            int lamps = vsf_lamps(record);
            vec3 q = vsf_lampPoint(ship, p);
            ivec3 dims = vsf_lampDims(ship);
            if (lamps == 0 || any(lessThanEqual(q, vec3(-reach))) || any(greaterThanEqual(q, vec3(dims) + reach))) continue;
            // For most of its box there is none. (Only for cells of a block or more: it looks 1.5 cells around.)
            if (ship.scale <= 1.001 && !vsf_anyLampsNear(lamps, dims, q)) continue;
            v_VsShadeShips.y |= 1u << uint(i / perBit);
            if (record != last) ships++;
            last = record;
            // The rest is to compare with the flood.
            if (u_VsFloodGridValid < 0) continue;
            lit = true;
            float light = vsf_boxLamps(ship, lamps, p);
            if (light > lampsMost) {
                lampsMost = light;
                lampsLost = max(vsf_boxLight(lamps + vsf_boxWords(dims), dims, clamp(q, vec3(0.0), vec3(dims))), 0.0);
            }
        } else {
            VsfMap map = vsf_map(record);
            if (vsf_upInto(p, map.up, vec3(-reach - 1.0), vec3(ship.dims) + reach + 1.0) < 0.0) continue;
            v_VsShadeShips.y |= 1u << uint(i / perBit);
            if (record != last) ships++;
            last = record;
            if (u_VsFloodGridValid >= 0) shade = max(shade, vsf_boxShade(ship, map, p));
        }
    }
    // No flood, only the ships' own boxes: gpuDynamicLightFlood is off. Each ship's own light then, whatever is in its way.
    if (u_VsFloodGridValid < 0 || ships == 0) return;
    v_VsShadeFlood.z = trust;
    vec3 worldPos = rel + vec3(renderOrigin);
    // alone: only ships with nothing of the world and no other ship within reach of their light. The flood has nothing to say then
    // that they do not know, and does not reach the ground under them.
    uint offset;
    if (!alone && vsf_section(cell >> 4, offset) && vsf_anyBlockDeficit(offset, cell, worldPos, normal)) v_VsShadeShips.x |= VSF_BLOCK_LIGHT;

    // On the world's grid a turned hull is some levels off from what it is, and by another amount after every bit it turns, which
    // was a flicker of its own. A ship by itself has to be further off than that; with two about, less will do.
    float off = ships > 1 ? 2.0 : 4.0;
    vec2 share = vec2(0.0);
    if (shade >= 0.0) {
        // The flood has more taken away than the ship does alone: something else is in the way as well. It has less: only where the
        // world keeps some of the sky off, so that the light comes from a side the ship is not on. Under the open sky nothing gives
        // back what the ship takes; there the flood is only short of it, as it is everywhere more than its reach under a hull.
        float own = max(vanilla + shade - 15.0, 0.0);
        float deficit = alone ? 0.0 : VSF_DEFICIT_AT(worldPos, normal).y;
        share.x = max(smoothstep(off, off + 3.0, deficit - own),
            smoothstep(1.5, 3.0, own - deficit) * smoothstep(0.0, 1.0, 15.0 - vanilla));
    }
    // What the flood lost beyond what the ship's own hull explains is something else in the way. (It has that in whole levels.)
    if (lit && !alone) share.y = smoothstep(off, off + 3.0, vsf_lostTrilinear(worldPos + normal * 0.5) - lampsLost);
    // A ship without boxes there is only the flood to ask about.
    v_VsShadeFlood.xy = max(share, vec2(only)) * trust;
}
#else
flat in uvec4 v_VsShadeShips;
#ifndef VS_SHADE_FLOOD_DECLARED
in vec3 v_VsShadeFlood;
#endif
#endif

#if !defined(VS_SHADE_VERTEX) || defined(VS_SHADE_NO_VARYINGS)

// Whether the flood has anything to say here about the light ships take away.
bool vsf_asksFlood() {
    return v_VsShadeFlood.x > 0.0 || (v_VsShadeShips.x & VSF_BLOCK_LIGHT) != 0u;
}

// The sky light ships take away (.x) and the light their lamps give (.y), in levels, from their own boxes. vanilla: the world's
// own sky light here.
vec2 vsf_shipsLight(vec3 rel, ivec3 renderOrigin, vec3 normal, float vanilla) {
    vec2 light = vec2(0.0);
    int list = int(v_VsShadeShips.x & VSF_LIST);
    int count = 32, perBit = 1;
    if ((v_VsShadeShips.x & VSF_GROUPED) != 0u) {
        count = int(vsf_shipWord(list));
        perBit = vsf_shipsPerBit(count);
    }
    int i = 0;
    for (uint left = v_VsShadeShips.y; left != 0u; left >>= 1u, i += perBit) {
        if ((left & 1u) == 0u) continue;
        for (int k = i; k < min(i + perBit, count); k++) {
            uint entry = vsf_shipWord(list + 1 + 2 * k);
            int record = int(v_VsShadeShips.w) + int(entry & 0xFFFFu) * VSF_RECORD_INTS;
            // With more than one to a bit there are some that do not matter here: they turn out to add nothing.
            if ((entry & VSF_OF_LAMPS) != 0u) {
                int lamps = vsf_lamps(record);
                if (lamps == 0 || uint(record) == v_VsShadeShips.z) continue;
                VsfShip ship = vsf_ship(record);
                light.y = max(light.y, vsf_boxLamps(ship, lamps, vsf_inBox(ship, rel, renderOrigin, normal)));
            } else {
                VsfMap map = vsf_map(record);
                if (map.size.x == 0) continue;
                VsfShip ship = vsf_ship(record);
                light.x = max(light.x, vsf_boxShade(ship, map, vsf_inBox(ship, rel, renderOrigin, normal)));
            }
        }
    }
    return vec2(max(vanilla + light.x - 15.0, 0.0), light.y);
}
#endif
