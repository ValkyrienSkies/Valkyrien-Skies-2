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

// A ship's record, as VsShipShade writes it (RECORD_INTS).
struct VsfShip {
    vec4 turn;       // with .move and .scale takes a point from .origin to its box's cells
    vec3 move;
    float scale;
    ivec3 dims;      // the size of the shade's box
    int reach;       // how many cells the lamps' box is wider than the ship on every side, 0 for no lamps
    uint data;       // where in the section buffer its boxes start, 28 bits, and the flags below
    ivec3 origin;
    vec3 up;         // the world's up in its axes that its shade is for, which a tilting ship is a few frames ahead of
    ivec2 map;       // the size of the map of its shadow, for all that is below it (compute/vs_shade_flat.comp)
    int nearest;     // which of the ship's axes the world's up is nearest to
    float strength;  // how much of its light and shade there is: less than 1 on the way to being too far off to be worth it
};
const uint VSF_BOX_START = 0x0FFFFFFFu;
const uint VSF_BOX_LAMPS = 1u << 30u;
const uint VSF_BOX_SHADE = 1u << 31u;
const uint VSF_ONLY_FLOOD = 1u << 29u;       // no boxes, for it is cut by a portal: .dims is its size in the world

VsfShip vsf_ship(int at) {
    VsfShip ship;
    ship.turn = vec4(vsf_shipFloat(at), vsf_shipFloat(at + 1), vsf_shipFloat(at + 2), vsf_shipFloat(at + 3));
    ship.move = vec3(vsf_shipFloat(at + 4), vsf_shipFloat(at + 5), vsf_shipFloat(at + 6));
    ship.scale = vsf_shipFloat(at + 7);
    uint xy = vsf_shipWord(at + 8), z = vsf_shipWord(at + 9), map = vsf_shipWord(at + 14);
    ship.dims = ivec3(xy & 0xFFFFu, xy >> 16u, z & 0xFFFFu);
    ship.reach = int((z >> 16u) & 0xFFu);
    ship.nearest = int(z >> 24u);
    ship.data = vsf_shipWord(at + 10);
    ship.origin = ivec3(vsf_shipWord(at + 11), vsf_shipWord(at + 12), vsf_shipWord(at + 13));
    ship.map = ivec2(map & 0xFFFFu, map >> 16u);
    ship.strength = vsf_shipFloat(at + 15);
    ship.up = vec3(vsf_shipFloat(at + 19), vsf_shipFloat(at + 20), vsf_shipFloat(at + 21));
    return ship;
}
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
// The lamps' box comes after the shade's. It has a second plane, what the ship's own hull keeps of their light.
vec3 vsf_lampPoint(VsfShip ship, vec3 p) { return p + float(ship.reach) - 1.0; }
ivec3 vsf_lampDims(VsfShip ship) { return ship.dims - 2 + 2 * ship.reach; }
int vsf_lampStart(VsfShip ship) {
    // Whether there is a shade before it: a ship has a map as well then.
    return int(ship.data & VSF_BOX_START) + (ship.map.x > 0 ? vsf_boxWords(ship.dims) : 0);
}

// The shade on the map straight under p, in levels. up: the world's up in the ship's axes.
float vsf_mapShade(VsfShip ship, vec3 up, vec3 p) {
    // Two of the ship's axes laid level, and evened out so that they are square to one another. VsShipShade.layFlat has the same.
    int near = ship.nearest;
    vec3 a = -up * up[(near + 1) % 3], b = -up * up[(near + 2) % 3];
    a[(near + 1) % 3] += 1.0;
    b[(near + 2) % 3] += 1.0;
    a = normalize(a);
    b = normalize(b);
    vec3 sum = normalize(a + b), diff = normalize(a - b);
    p -= 0.5 * vec3(ship.dims);
    vec2 at = vec2(dot(p, sum + diff), dot(p, sum - diff)) * 0.70710678 + 0.5 * vec2(ship.map);
    if (any(lessThan(at, vec2(0.0))) || any(greaterThanEqual(at, vec2(ship.map)))) return 0.0;
    ivec2 c = ivec2(at);
    vec2 f = at - vec2(c);
    // Behind the lamps' two planes, if it has any.
    int data = vsf_lampStart(ship) + (ship.reach > 0 ? 2 * vsf_boxWords(vsf_lampDims(ship)) : 0);
    vec2 row[2];
    for (int i = 0; i < 2; i++) {
        int k = c.x + (ship.map.x + 1) * (c.y + i);
        uint bytes = texelFetch(u_VsWorldFromShipSections, data + (k >> 2)).r >> uint((k & 3) << 3);
        if ((k & 3) == 3) bytes = (bytes & 0xFFu) | (texelFetch(u_VsWorldFromShipSections, data + (k >> 2) + 1).r << 8u);
        row[i] = vec2(float(bytes & 0xFFu), float((bytes >> 8u) & 0xFFu));
    }
    vec2 across = mix(row[0], row[1], f.y);
    return mix(across.x, across.y, f.x) * (1.0 / 16.0);
}

// The sky light one ship takes away at p, a point in its box's cells, in levels. In the box it is the box's, below it the map's, and
// from the one to the other over the first blocks.
float vsf_boxShade(VsfShip ship, vec3 p) {
    if ((ship.data & VSF_BOX_SHADE) == 0u) return 0.0;
    vec3 size = vec3(ship.dims);
    vec3 up = ship.up;
    float t = vsf_upInto(p, up, vec3(0.0), size);
    float below = clamp(t * 0.5, 0.0, 1.0);
    if (t < 0.0) {
        if (dot(p - 0.5 * size, up) >= 0.0) return 0.0;
        below = 1.0;
    }
    // Each called in one place: the driver takes a function's time for every one.
    float shade = below > 0.0 ? vsf_mapShade(ship, up, p) : 0.0;
    if (below < 1.0) {
        float inBox = vsf_boxLight(int(ship.data & VSF_BOX_START), ship.dims, clamp(p + up * t, vec3(0.0), size));
        shade = mix(inBox < 0.0 ? 15.0 : inBox, shade, below);
    }
    return shade * ship.strength;
}

float vsf_boxLamps(VsfShip ship, vec3 p) {
    if ((ship.data & VSF_BOX_LAMPS) == 0u) return 0.0;
    ivec3 dims = vsf_lampDims(ship);
    p = vsf_lampPoint(ship, p);
    if (any(lessThan(p, vec3(0.0))) || any(greaterThan(p, vec3(dims)))) return 0.0;
    return max(vsf_boxLight(vsf_lampStart(ship), dims, p), 0.0) * ship.strength;
}

// The ships that can matter anywhere in a column of 16 by 16 blocks of the world, however high or low: where their list
// starts, 0 for none. It is how many there are, then two words for each: its record, and the blocks up y it matters in,
// lowest in the low half. VsShipShade.writeColumns.
int vsf_column(ivec2 column) {
    // The last ints of the buffer say where the table of columns is.
    int table = int(vsf_shipWord(textureSize(u_VsWorldFromShipSections) - 4));
    if (table == 0) return 0;
    int x = column.x - int(vsf_shipWord(table));
    if (x < 0 || x >= int(vsf_shipWord(table + 1))) return 0;
    int row = int(vsf_shipWord(table + 2 + x));
    if (row == 0) return 0;
    int z = column.y - int(vsf_shipWord(row));
    return z < 0 || z >= int(vsf_shipWord(row + 1)) ? 0 : int(vsf_shipWord(row + 2 + z));
}

// 0 when neither the boxes nor the flood could be produced this frame; then ships take no light away and give none, rather than what
// a grid nothing refreshed has. -1: the boxes only, no flood. 1, or in a ship's program 2 when some ship gives off light: both.
uniform int u_VsFloodGridValid;

const uint VSF_BLOCK_LIGHT = 1u << 28u;  // ships take away some of the world's block light near here
const uint VSF_GROUPED = 1u << 29u;      // the list is longer than 32: a bit is for as many of it as it takes

// How many of a list of `count` ships there are to a bit.
int vsf_shipsPerBit(int count) { return (count + 31) >> 5; }

#ifdef VS_SHADE_VERTEX
// The ships that matter here. .x: where the column's list of them is, 28 bits, and the flags below. Which of the list, a bit
// each: for their shade .y, for their lamps .z. .w: the record of the ship being drawn, whose lamps do not count, or 0. All of the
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
    int list = vsf_column(cell.xz >> 4);
    if (list == 0) return;
    int count = int(vsf_shipWord(list));
    int perBit = vsf_shipsPerBit(count);
    v_VsShadeShips.x = uint(list) | (perBit > 1 ? VSF_GROUPED : 0u);

    // A triangle's points are within 1.5 of each of its corners, so a ship that can matter to one of them does for all three
    // when each looks that much further.
    const float REACH = 1.5;
    int ships = 0;
    float shade = -1.0, lamps = 0.0, lampsLost = 0.0, only = 0.0, trust = 1.0;
    bool lit = false, alone = true;
    for (int i = 0; i < count; i++) {
        uint heights = vsf_shipWord(list + 2 + 2 * i);
        if (cell.y < int(heights << 16u) >> 16 || cell.y > int(heights) >> 16) continue;
        int record = int(vsf_shipWord(list + 1 + 2 * i));
        VsfShip ship = vsf_ship(record);
        alone = alone && vsf_shipAlone(record);
        uint bit = 1u << uint(i / perBit);
        if ((ship.data & VSF_ONLY_FLOOD) != 0u) {
            // From its box, .move and .dims, out: how far light goes, less at the end of that, where there is little left of it.
            vec3 p = out_ + vec3(renderOrigin - ship.origin) - ship.move;
            vec3 gap = max(max(-p, p - vec3(ship.dims)), vec3(0.0));
            only = max(only, 1.0 - smoothstep(11.0, 15.0, length(gap)));
            trust = min(trust, vsf_shipFlooded(record));
            ships++;
            continue;
        }
        if (vsf_shipIndex(record) == selfShip) {
            v_VsShadeShips.w = uint(record);
            ship.data &= ~VSF_BOX_LAMPS;
        }
        vec3 p = vsf_inBox(ship, rel, renderOrigin, normal);
        vec3 up = ship.up;
        float reach = REACH * ship.scale;
        bool shades = (ship.data & VSF_BOX_SHADE) != 0u && vsf_upInto(p, up, vec3(-reach - 1.0), vec3(ship.dims) + reach + 1.0) >= 0.0;
        vec3 q = vsf_lampPoint(ship, p);
        bool lights = (ship.data & VSF_BOX_LAMPS) != 0u && all(greaterThan(q, vec3(-reach))) && all(lessThan(q, vec3(vsf_lampDims(ship)) + reach));
        float flooded = vsf_shipFlooded(record);
        if (flooded < 1.0) {
            // The flood does not know this ship, or is about to forget it, and says nothing where it matters. From there on
            // it comes back in gradually. Where this ship's shade falls far below it, that is to the sides.
            vec3 high = vec3(ship.dims);
            float t = vsf_upInto(p, up, vec3(0.0), high);
            vec3 to = p + up * max(t, 0.0);
            vec3 gap = max(max(-to, to - high), vec3(0.0));
            // Beside a level ship's column the way up misses: what counts is how far it is off to the side.
            if (dot(p - 0.5 * high, up) < 0.0) gap -= up * dot(gap, up);
            trust = min(trust, mix(flooded, 1.0, smoothstep(10.0, 15.0, length(gap) / ship.scale)));
        }
        if (!shades && !lights) continue;
        if (shades) v_VsShadeShips.y |= bit;
        if (lights) v_VsShadeShips.z |= bit;
        ships++;
        // The rest is to compare with the flood.
        if (u_VsFloodGridValid < 0) continue;
        if (shades) shade = max(shade, vsf_boxShade(ship, p));
        if (lights) {
            lit = true;
            float light = vsf_boxLamps(ship, p);
            if (light > lamps) {
                lamps = light;
                ivec3 dims = vsf_lampDims(ship);
                lampsLost = max(vsf_boxLight(vsf_lampStart(ship) + vsf_boxWords(dims), dims, clamp(q, vec3(0.0), vec3(dims))), 0.0);
            }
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
    int list = int(v_VsShadeShips.x & VSF_BOX_START);
    int count = 32, perBit = 1;
    if ((v_VsShadeShips.x & VSF_GROUPED) != 0u) {
        count = int(vsf_shipWord(list));
        perBit = vsf_shipsPerBit(count);
    }
    int i = 0;
    for (uvec2 left = v_VsShadeShips.yz; (left.x | left.y) != 0u; left >>= 1u, i += perBit) {
        if (((left.x | left.y) & 1u) == 0u) continue;
        for (int k = i; k < min(i + perBit, count); k++) {
            int record = int(vsf_shipWord(list + 1 + 2 * k));
            VsfShip ship = vsf_ship(record);
            // What the vertex stage found it is needed for. Another ship of the same bit turns out not to be here.
            if ((ship.data & VSF_ONLY_FLOOD) != 0u) continue;
            if ((left.x & 1u) == 0u) ship.data &= ~VSF_BOX_SHADE;
            if ((left.y & 1u) == 0u || uint(record) == v_VsShadeShips.w) ship.data &= ~VSF_BOX_LAMPS;
            vec3 p = vsf_inBox(ship, rel, renderOrigin, normal);
            light = max(light, vec2(vsf_boxShade(ship, p), vsf_boxLamps(ship, p)));
        }
    }
    return vec2(max(vanilla + light.x - 15.0, 0.0), light.y);
}
#endif
