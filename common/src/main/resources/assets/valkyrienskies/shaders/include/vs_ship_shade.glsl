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
const uint VSF_SHIPS_START_INTS = 5286u;
const uint VSF_LOST_START_INTS = 5298u;
const int VSF_SHIPS_PER_SECTION = 12;
// Ships one triangle can have. Where more of them overlap the flood has it all.
const int VSF_SHADE_SLOTS = 4;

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

// A ship's boxes, as VsShipShade packs them in two words:
//   .x: size of the shade's box, nine bits an axis, then how many cells the lamps' box is wider than the ship on every side
//   .y: where in the section buffer they start, 28 bits, and the flags below. The lamps' box comes after the shade's.
const uint VSF_BOX_START = 0x0FFFFFFFu;
const uint VSF_BOX_BLOCK_LIGHT = 1u << 28u;  // not of a box: ships take away some of the world's block light near here
const uint VSF_BOX_HAS_SHADE = 1u << 29u;    // whether there is a shade before the lamps' light
const uint VSF_BOX_LAMPS = 1u << 30u;
const uint VSF_BOX_SHADE = 1u << 31u;

ivec3 vsf_boxDims(uvec2 box) {
    return ivec3(box.x & 511u, (box.x >> 9u) & 511u, (box.x >> 18u) & 511u);
}
int vsf_boxWords(ivec3 dims) {
    return ((dims.x + 1) * (dims.y + 1) * (dims.z + 1) + 3) >> 2;
}
// The map of its shadow, for all that is below it (compute/vs_shade_flat.comp), comes last of its boxes. A word: the map's size
// in cells, ten bits a side, and which of the ship's axes the world's up is nearest to.
ivec2 vsf_mapSize(uint map) {
    return ivec2(map & 1023u, (map >> 10u) & 1023u);
}

// The shade on the map straight under p, in levels. up: the world's up in the ship's axes.
float vsf_mapShade(uvec2 box, uint map, vec3 up, vec3 p) {
    // Two of the ship's axes laid level, and evened out so that they are square to one another. VsShipShade.layFlat has the same.
    int near = int(map >> 20u);
    vec3 a = -up * up[(near + 1) % 3], b = -up * up[(near + 2) % 3];
    a[(near + 1) % 3] += 1.0;
    b[(near + 2) % 3] += 1.0;
    a = normalize(a);
    b = normalize(b);
    vec3 sum = normalize(a + b), diff = normalize(a - b);
    p -= 0.5 * vec3(vsf_boxDims(box));
    ivec2 size = vsf_mapSize(map);
    vec2 at = vec2(dot(p, sum + diff), dot(p, sum - diff)) * 0.70710678 + 0.5 * vec2(size);
    if (any(lessThan(at, vec2(0.0))) || any(greaterThanEqual(at, vec2(size)))) return 0.0;
    ivec2 c = ivec2(at);
    vec2 f = at - vec2(c);
    // Behind the lamps' two planes, if it has any.
    int data = int(box.y & VSF_BOX_START) + vsf_boxWords(vsf_boxDims(box));
    if (box.x >> 27u != 0u) data += 2 * vsf_boxWords(vsf_boxDims(box) - 2 + 2 * int(box.x >> 27u));
    vec2 row[2];
    for (int i = 0; i < 2; i++) {
        int k = c.x + (size.x + 1) * (c.y + i);
        uint bytes = texelFetch(u_VsWorldFromShipSections, data + (k >> 2)).r >> uint((k & 3) << 3);
        if ((k & 3) == 3) bytes = (bytes & 0xFFu) | (texelFetch(u_VsWorldFromShipSections, data + (k >> 2) + 1).r << 8u);
        row[i] = vec2(float(bytes & 0xFFu), float((bytes >> 8u) & 0xFFu));
    }
    vec2 across = mix(row[0], row[1], f.y);
    return mix(across.x, across.y, f.x) * (1.0 / 16.0);
}

// The sky light one ship takes away at p, a point in its box's cells, in levels. In the box it is the box's, below it the map's, and
// from the one to the other over the first blocks.
float vsf_boxShade(uvec2 box, uint map, vec4 turn, vec3 p) {
    if ((box.y & VSF_BOX_SHADE) == 0u) return 0.0;
    vec3 size = vec3(vsf_boxDims(box));
    vec3 up = vsf_turn(turn, vec3(0.0, 1.0, 0.0));
    float t = vsf_upInto(p, up, vec3(0.0), size);
    float below = clamp(t * 0.5, 0.0, 1.0);
    if (t < 0.0) {
        if (dot(p - 0.5 * size, up) >= 0.0) return 0.0;
        below = 1.0;
    }
    // Each called in one place: the driver takes a function's time for every one.
    float shade = below > 0.0 ? vsf_mapShade(box, map, up, p) : 0.0;
    if (below >= 1.0) return shade;
    float inBox = vsf_boxLight(int(box.y & VSF_BOX_START), vsf_boxDims(box), clamp(p + up * t, vec3(0.0), size));
    return mix(inBox < 0.0 ? 15.0 : inBox, shade, below);
}

// The lamps' box has a second plane, what the ship's own hull keeps of their light.
vec3 vsf_lampPoint(uvec2 box, vec3 p) {
    return p + float(box.x >> 27u) - 1.0;
}
ivec3 vsf_lampDims(uvec2 box) {
    return vsf_boxDims(box) - 2 + 2 * int(box.x >> 27u);
}
int vsf_lampStart(uvec2 box) {
    return int(box.y & VSF_BOX_START) + ((box.y & VSF_BOX_HAS_SHADE) != 0u ? vsf_boxWords(vsf_boxDims(box)) : 0);
}
float vsf_boxLamps(uvec2 box, vec3 p) {
    if ((box.y & VSF_BOX_LAMPS) == 0u) return 0.0;
    ivec3 dims = vsf_lampDims(box);
    p = vsf_lampPoint(box, p);
    if (any(lessThan(p, vec3(0.0))) || any(greaterThan(p, vec3(dims)))) return 0.0;
    return max(vsf_boxLight(vsf_lampStart(box), dims, p), 0.0);
}

uint vsf_shipWord(int at) { return texelFetch(u_VsWorldFromShipSections, at).r; }
float vsf_shipFloat(int at) { return uintBitsToFloat(vsf_shipWord(at)); }

// A ship's record, as VsShipShade writes it: the turn and the move with the scale that take a point from `origin` to its box's cells, its
// boxes and its shadow's map.
struct VsfShip {
    vec4 turn;
    vec4 move;
    uvec2 box;
    uint map;
    ivec3 origin;
};
VsfShip vsf_ship(int at) {
    VsfShip ship;
    ship.turn = vec4(vsf_shipFloat(at), vsf_shipFloat(at + 1), vsf_shipFloat(at + 2), vsf_shipFloat(at + 3));
    ship.move = vec4(vsf_shipFloat(at + 4), vsf_shipFloat(at + 5), vsf_shipFloat(at + 6), vsf_shipFloat(at + 7));
    ship.box = uvec2(vsf_shipWord(at + 8), vsf_shipWord(at + 9));
    ship.origin = ivec3(vsf_shipWord(at + 10), vsf_shipWord(at + 11), vsf_shipWord(at + 12));
    ship.map = vsf_shipWord(at + 14);
    return ship;
}
// Half a block out of a face at rel, from renderOrigin, in the ship's box's cells.
vec3 vsf_inBox(VsfShip ship, vec3 rel, ivec3 renderOrigin, vec3 normal) {
    return vsf_turn(ship.turn, rel + vec3(renderOrigin - ship.origin) + normal * 0.5) * ship.move.w + ship.move.xyz;
}

// 0 when neither the boxes nor the flood could be produced this frame; then ships take no light away and give none, rather than what
// a grid nothing refreshed has. -1: the boxes only, no flood. 1, or in a ship's program 2 when some ship gives off light: both.
uniform int u_VsFloodGridValid;

#ifdef VS_SHADE_VERTEX
// The ships that matter here: where their records are, 28 bits, with the flags below on top, 0 for none. A varying costs every
// triangle on screen, and all that is in the records came over in seven of them once, at a quarter of the time a fleet took.
// VS_SHADE_NO_VARYINGS: for a program that has no room for any and lights its vertices; both halves are the vertex stage's then.
#ifdef VS_SHADE_NO_VARYINGS
uvec4 v_VsShadeShips;
#else
flat out uvec4 v_VsShadeShips;
#endif
// How far to go by the flood instead: for the sky (.x), for lamps (.y). An includer short of varyings declares it itself, before this,
// with a component more for something else, and defines VS_SHADE_FLOOD_DECLARED.
#ifndef VS_SHADE_FLOOD_DECLARED
#ifdef VS_SHADE_NO_VARYINGS
vec2 v_VsShadeFlood;
#else
out vec2 v_VsShadeFlood;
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
    v_VsShadeFlood.xy = vec2(0.0);
    if (u_VsFloodGridValid == 0) return;
    ivec3 cell = ivec3(floor(rel + normal * 0.5)) + renderOrigin;
    uint offset;
    if (!vsf_section(cell >> 4, offset)) return;
    int first = int(vsf_shipWord(int(offset + VSF_SHIPS_START_INTS)));
    if (first == 0) return;

    // A triangle's points are within 1.5 of each of its corners, so a ship that can matter to one of them does for all three
    // when each looks that much further.
    const float REACH = 1.5;
    int slots = 0;
    float shade = -1.0, lamps = 0.0, lampsLost = 0.0;
    // Too many ships here, or one without boxes: all of it by the flood.
    bool lit = false, full = first == -1, alone = true;
    for (int i = 0; i < VSF_SHIPS_PER_SECTION && first != -1; i++) {
        int record = i == 0 ? first : int(vsf_shipWord(int(offset + VSF_SHIPS_START_INTS) + i));
        if (record == 0) break;
        VsfShip ship = vsf_ship(record);
        uvec2 box = ship.box;
        alone = alone && vsf_shipWord(record + 15) != 0u;
        bool self = int(vsf_shipWord(record + 13)) == selfShip;
        if (self) box.y &= ~VSF_BOX_LAMPS;
        vec3 p = vsf_inBox(ship, rel, renderOrigin, normal);
        vec3 up = vsf_turn(ship.turn, vec3(0.0, 1.0, 0.0));
        float reach = REACH * ship.move.w;
        bool shades = (box.y & VSF_BOX_SHADE) != 0u && vsf_upInto(p, up, vec3(-reach - 1.0), vec3(vsf_boxDims(box)) + reach + 1.0) >= 0.0;
        vec3 q = vsf_lampPoint(box, p);
        bool lights = (box.y & VSF_BOX_LAMPS) != 0u && all(greaterThan(q, vec3(-reach))) && all(lessThan(q, vec3(vsf_lampDims(box)) + reach));
        if (!shades && !lights) continue;
        if (!shades) box.y &= ~VSF_BOX_SHADE;
        if (!lights) box.y &= ~VSF_BOX_LAMPS;
        uint uses = uint(record) | (box.y & (VSF_BOX_SHADE | VSF_BOX_LAMPS));
        if (slots == VSF_SHADE_SLOTS) {
            // One too many. A ship's own shade on it goes before others'.
            full = true;
            if (self) v_VsShadeShips[VSF_SHADE_SLOTS - 1] = uses;
            continue;
        }
        v_VsShadeShips[slots] = uses;
        slots++;
        // The rest is to compare with the flood.
        if (u_VsFloodGridValid < 0) continue;
        if (shades) shade = max(shade, vsf_boxShade(box, ship.map, ship.turn, p));
        if (lights) {
            lit = true;
            float light = vsf_boxLamps(box, p);
            if (light > lamps) {
                lamps = light;
                ivec3 dims = vsf_lampDims(box);
                lampsLost = max(vsf_boxLight(vsf_lampStart(box) + vsf_boxWords(dims), dims, clamp(q, vec3(0.0), vec3(dims))), 0.0);
            }
        }
    }
    // No flood, only the ships' own boxes: gpuDynamicLightFlood is off, or there are more ships than it can take. Each
    // ship's own light then, whatever is in its way.
    if (u_VsFloodGridValid < 0) return;
    if (full) {
        v_VsShadeFlood.xy = vec2(1.0);
        v_VsShadeShips.x |= VSF_BOX_BLOCK_LIGHT;
        return;
    }
    if (slots == 0) return;
    vec3 worldPos = rel + vec3(renderOrigin);
    // alone: only ships with nothing of the world and no other ship within reach of their light. The flood has nothing to say then
    // that they do not know, and does not reach the ground under them.
    if (!alone && vsf_anyBlockDeficit(offset, cell, worldPos, normal)) v_VsShadeShips.x |= VSF_BOX_BLOCK_LIGHT;

    // On the world's grid a turned hull is some levels off from what it is, and by another amount after every bit it turns, which
    // was a flicker of its own. A ship by itself has to be further off than that; with two about, less will do.
    float off = slots > 1 ? 2.0 : 4.0;
    if (shade >= 0.0) {
        // The flood has more taken away than the ship does alone: something else is in the way as well. It has less: only where the
        // world keeps some of the sky off, so that the light comes from a side the ship is not on. Under the open sky nothing gives
        // back what the ship takes; there the flood is only short of it, as it is everywhere more than its reach under a hull.
        float own = max(vanilla + shade - 15.0, 0.0);
        float deficit = alone ? 0.0 : VSF_DEFICIT_AT(worldPos, normal).y;
        v_VsShadeFlood.x = max(smoothstep(off, off + 3.0, deficit - own),
            smoothstep(1.5, 3.0, own - deficit) * smoothstep(0.0, 1.0, 15.0 - vanilla));
    }
    // What the flood lost beyond what the ship's own hull explains is something else in the way. (It has that in whole levels.)
    if (lit && !alone) v_VsShadeFlood.y = smoothstep(off, off + 3.0, vsf_lostTrilinear(worldPos + normal * 0.5) - lampsLost);
}
#else
flat in uvec4 v_VsShadeShips;
#ifndef VS_SHADE_FLOOD_DECLARED
in vec2 v_VsShadeFlood;
#endif
#endif

#if !defined(VS_SHADE_VERTEX) || defined(VS_SHADE_NO_VARYINGS)

// Whether the flood has anything to say here about the light ships take away.
bool vsf_asksFlood() {
    return v_VsShadeFlood.x > 0.0 || (v_VsShadeShips.x & VSF_BOX_BLOCK_LIGHT) != 0u;
}

// The sky light ships take away (.x) and the light their lamps give (.y), in levels, from their own boxes. vanilla: the world's
// own sky light here.
vec2 vsf_shipsLight(vec3 rel, ivec3 renderOrigin, vec3 normal, float vanilla) {
    const uint USES = VSF_BOX_SHADE | VSF_BOX_LAMPS;
    vec2 light = vec2(0.0);
    for (int s = 0; s < VSF_SHADE_SLOTS; s++) {
        uint ships = s == 0 ? v_VsShadeShips.x : s == 1 ? v_VsShadeShips.y : s == 2 ? v_VsShadeShips.z : v_VsShadeShips.w;
        if ((ships & USES) == 0u) break;
        VsfShip ship = vsf_ship(int(ships & VSF_BOX_START));
        // What the vertex stage found it is needed for.
        ship.box.y = (ship.box.y & ~USES) | (ships & USES);
        vec3 p = vsf_inBox(ship, rel, renderOrigin, normal);
        light = max(light, vec2(vsf_boxShade(ship.box, ship.map, ship.turn, p), vsf_boxLamps(ship.box, p)));
    }
    return vec2(max(vanilla + light.x - 15.0, 0.0), light.y);
}
#endif
