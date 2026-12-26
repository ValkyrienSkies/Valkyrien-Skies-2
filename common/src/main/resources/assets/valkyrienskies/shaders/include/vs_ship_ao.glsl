// ===== Ship AO ===========================================================================================
// The AO that ships' blocks cast on terrain and on other ships, for the VS chunk shaders and, through
// IrisTerrainLightingShader, shader packs' terrain programs. Both stages import this file: the vertex shader with
// VS_AO_VERTEX defined, the fragment shader without. VS_AO_NO_VARYINGS, in the vertex stage only: nothing goes on to
// the fragments, and vsao_vertexAo gives the AO at the vertex.
//
// Each block casts an octagonal tent built from |x|, |y| and |x|+|y|, where (x, y) is its offset from the surface point in
// the plane of the face, along axes of its own ship. Every fragment sums the tents of every block of every ship in reach of
// it, from the blocks themselves: a ship's are a bit each on its own grid, so a point moved onto that grid finds the few that
// can shade it whatever the size of the ship. Nothing is left out and nothing depends on which triangle a point is in, so there
// is nothing to break off along a triangle's edge, and a crowd of ships shades like one ship of the same blocks.
//
// The vertex stage only narrows down the ships: a bit for each that has a block near enough to shade some point of the
// triangle. All of it is one flat varying.

// VsShipOccluderList has the layout. Floats are stored by their bits.
uniform usamplerBuffer u_VsShipOccluders;
// How many ships are in it.
uniform int u_VsShipOccluderCount;

const int VSAO_RECORD_TEXELS = 4;
// A block shades a point only within 1.5 of it along each of the face's axes, and weighs on its corner fill within 1.58
// (see vsao_addVoxel), both within 1.5 in front of it.
const float VSAO_ALONG = 1.58;
const float VSAO_FRONT = 1.5;
// How far a point of a triangle can be from any of its corners: terrain and ship faces are unit quads. A little more than
// sqrt(2), for rounding.
const float VSAO_TRIANGLE = 1.45;
// Corner fills weighed at a time; a point with more goes through its blocks again. See vsao_addVoxel.
const int VSAO_CORNERS = 8;

struct VsaoShip {
    vec4 turn;       // ship to world
    ivec3 anchor;    // with .shift, where the centre of the ship's first block is
    vec3 shift;
    float perBlock;  // 1 / scale
    int index;       // as u_VsSelfShipIndex
    float strength;  // less than 1 for a ship on the way to being too far off to be worth it
    ivec3 size;      // in blocks
    int bits;        // the texel its blocks start at
    int cuts;        // the texel its cuts start at, and how many
    int cutCount;
};

VsaoShip vsao_ship(int texel) {
    uvec4 a = texelFetch(u_VsShipOccluders, texel);
    uvec4 b = texelFetch(u_VsShipOccluders, texel + 1);
    uvec4 c = texelFetch(u_VsShipOccluders, texel + 2);
    uvec4 d = texelFetch(u_VsShipOccluders, texel + 3);
    VsaoShip ship;
    ship.turn = uintBitsToFloat(a);
    ship.anchor = ivec3(b.xyz);
    ship.index = int(b.w & 0xFFFFFFu);
    ship.strength = float(b.w >> 24u) * (1.0 / 255.0);
    ship.shift = uintBitsToFloat(c.xyz);
    ship.perBlock = uintBitsToFloat(c.w);
    ship.size = ivec3(d.x & 0xFFFFu, d.x >> 16u, d.y & 0xFFFFu);
    ship.cutCount = int(d.y >> 16u);
    ship.bits = int(d.z);
    ship.cuts = int(d.w);
    return ship;
}

vec3 vsao_toShip(vec4 q, vec3 v) {
    vec3 back = -q.xyz;
    return v + 2.0 * cross(back, cross(back, v) + q.w * v);
}

// A point, from renderOrigin, on the ship's grid: the centres of its blocks are the integers from 0 to size - 1.
vec3 vsao_onGrid(VsaoShip ship, vec3 rel, ivec3 renderOrigin) {
    return vsao_toShip(ship.turn, rel + vec3(renderOrigin - ship.anchor) - ship.shift) * ship.perBlock;
}

// Two axes along a face, square to one another.
void vsao_faceAxes(vec3 n, out vec3 u, out vec3 v) {
    vec3 helper = abs(n.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    u = normalize(cross(helper, n));
    v = cross(n, u);
}

// The blocks that can shade a point p of a face, or with more > 0 any point of the face within that of p: the box around the
// slab in front of the face, in whole blocks of the ship. Empty, first > last, where the ship does not come near.
void vsao_range(VsaoShip ship, vec3 p, vec3 n, vec3 u, vec3 v, float more, out ivec3 first, out ivec3 last) {
    vec3 middle = p + (0.5 * VSAO_FRONT) * n;
    vec3 reach = VSAO_ALONG * (abs(u) + abs(v)) + (0.5 * VSAO_FRONT) * abs(n) + more * sqrt(max(vec3(0.0), 1.0 - n * n));
    // A block that only just touches weighs nothing. For one point the slack is the other way about, else a face against
    // the grid would look through a layer more for nothing.
    reach += more > 0.0 ? 0.002 : -0.0005;
    first = max(ivec3(ceil(middle - reach)), ivec3(0));
    last = min(ivec3(floor(middle + reach)), ship.size - 1);
}

// The texel with a block's bit, and which bit it is: 8 blocks along x by 4 along z in each component, 4 layers up y.
int vsao_texel(VsaoShip ship, ivec3 block) {
    ivec3 cell = block >> ivec3(3, 2, 2);
    ivec3 cells = (ship.size + ivec3(7, 3, 3)) >> ivec3(3, 2, 2);
    return ship.bits + cell.x + cells.x * (cell.z + cells.z * cell.y);
}

// The ships near the cell a point is in: where in the list they start, and how many.
ivec2 vsao_listAt(vec3 rel, ivec3 renderOrigin) {
    uvec4 a = texelFetch(u_VsShipOccluders, 0);
    uvec4 b = texelFetch(u_VsShipOccluders, 1);
    ivec3 cell = ivec3(floor((rel + vec3(renderOrigin - ivec3(a.xyz))) * uintBitsToFloat(a.w)));
    ivec3 cells = ivec3(b.xyz);
    if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, cells))) return ivec2(0);
    int k = cell.x + cells.x * (cell.y + cells.y * cell.z);
    uvec4 pair = texelFetch(u_VsShipOccluders, int(b.w) + (k >> 1));
    return ivec2((k & 1) == 0 ? pair.xy : pair.zw);
}

int vsao_listed(int entry) {
    uvec4 four = texelFetch(u_VsShipOccluders, entry >> 2);
    int k = entry & 3;
    return int(k == 0 ? four.x : k == 1 ? four.y : k == 2 ? four.z : four.w);
}

// ----- the AO of a point ----------------------------------------------------------------------------------

// Running sums for one point. The corner fill needs two passes over the same blocks: the first adds every block's
// octagon and lists the blocks that could fill a corner here, the second weighs each listed block's fill by the blocks
// around it.
struct VsaoSums {
    float occlusion;
    // Candidates come VSAO_CORNERS at a time: how many there are, and how many were in the batches before this one.
    int corners;
    int done;
    // A candidate's (x, y) offset from the point, its fill, and its normal falloff fn.
    vec4 corner[VSAO_CORNERS];
    // A candidate's weight from every block, itself included, so it is fn above that without others (a candidate is within
    // 1.5 on both axes, where the reach fade is 1).
    float weight[VSAO_CORNERS];
};

// Constant indices only, here and wherever the arrays are read: indexed by a variable, the whole struct lives in local
// memory, and every block stored and reloaded all of it. In a crowd of ships that was nine tenths of the frame. A loop
// around these calls stays rolled and does the same.
void vsao_listCorner(int i, vec4 candidate, inout VsaoSums sums) {
    if (i == sums.corners - sums.done) {
        sums.corner[i] = candidate;
        sums.weight[i] = 0.0;
    }
}

// Adds this block's weight to candidate i where it has the candidate's diagonal cell as a diagonal cell too. See vsao_addVoxel.
void vsao_weighCorner(int i, vec2 xy, float fn, inout VsaoSums sums) {
    if (i >= sums.corners - sums.done) return;
    // The candidate's diagonal cell holding this point: one block from the candidate towards the point on both axes. Its
    // fill is nonzero only where |x|, |y| > 0.5, so sign() is safe.
    vec2 cellCentre = sums.corner[i].xy - sign(sums.corner[i].xy);
    vec2 t = max(vec2(0.0), 1.0 - abs(abs(xy - cellCentre) - 1.0));
    vec2 reach = clamp((VSAO_ALONG - abs(xy)) * (1.0 / 0.08), 0.0, 1.0);
    sums.weight[i] += fn * t.x * t.y * reach.x * reach.y;
}

// Adds candidate i's fill, weighed by the blocks around it.
void vsao_fillCorner(int i, inout VsaoSums sums) {
    if (i >= sums.corners - sums.done) return;
    // Less the candidate's own weight, which is its fn.
    sums.occlusion += sums.corner[i].z * clamp(sums.weight[i] - sums.corner[i].w, 0.0, 1.0);
}

const int VSAO_SUM = 0;    // octagons, and the first batch of candidates
const int VSAO_LIST = 1;   // a later batch of candidates
const int VSAO_WEIGH = 2;  // the listed candidates' weights

// Adds one block. (x, y) is its offset from the point in the face plane and dn its distance in front of the face, in blocks:
//   * edge falloff: fU = clamp(1.5 - |x|), the same for y: full across the block's own footprint, linear
//     to zero one block past it;
//   * the octagon: min(fU, fV, clamp(2 - (|x|+|y|))). Its diagonal cut through the corner cells is
//     vanilla's clean triangle;
//   * the corner fill fU * fV - octagon, which only lands in the block's four diagonal cells. Vanilla fills
//     a diagonal cell like that when another block also has it as a diagonal cell (the gap in X_X), and
//     leaves an isolated block's triangle alone.
// Weighted by 1/3 and by the normal falloff fn below.
//
// The fill used to switch on wherever a second block's own fill reached the point. Off the grid that
// edge runs through the middle of a cell: a 1.5 block gap showed a hard-edged strip. Instead, the fill in
// diagonal cell D is weighed by how near each other block is to having D as a diagonal cell too:
// h(dx) * h(dy) of its offset from D's centre, h(t) = max(0, 1 - ||t| - 1|), which is 1 at the diagonal
// spot and 0 next to D or two cells away. That weight is the same across all of D and the fill is zero on
// D's edges, so nothing can step inside a cell, and it moves continuously with the ships. On the grid it is
// exactly 1 or 0, the same as the old rule.
//
// A block at the diagonal spot of D can be up to 2.5 from the point along an axis. The weight fades each block out from 1.5
// to 1.58 along each axis. Grid neighbours that count are never past 1.5, so on the grid nothing changes, and the
// fade is still continuous.
void vsao_addVoxel(vec2 xy, float dn, float strength, int pass, inout VsaoSums sums) {
    if (dn <= 0.0 || dn >= VSAO_FRONT) return;
    vec2 axy = abs(xy);
    if (max(axy.x, axy.y) >= (pass == VSAO_WEIGH ? VSAO_ALONG : 1.5)) return;
    // Fades in over the first half block as well as out over the last, so a block whose centre crosses the
    // face plane eases in instead of switching on at full weight. Blocks on the grid sit at 0.5 and 1.5,
    // where this is exactly 1 and 0 as before.
    float fn = smoothstep(0.0, 0.5, dn) * (1.0 - smoothstep(0.5, 1.5, dn)) * strength;

    if (pass == VSAO_WEIGH) {
        vsao_weighCorner(0, xy, fn, sums);
        vsao_weighCorner(1, xy, fn, sums);
        vsao_weighCorner(2, xy, fn, sums);
        vsao_weighCorner(3, xy, fn, sums);
        vsao_weighCorner(4, xy, fn, sums);
        vsao_weighCorner(5, xy, fn, sums);
        vsao_weighCorner(6, xy, fn, sums);
        vsao_weighCorner(7, xy, fn, sums);
        return;
    }
    vec2 f = clamp(1.5 - axy, 0.0, 1.0);
    float octagon = min(min(f.x, f.y), clamp(2.0 - (axy.x + axy.y), 0.0, 1.0));
    float fill = (1.0 / 3.0) * fn * (f.x * f.y - octagon);
    if (pass == VSAO_SUM) sums.occlusion += (1.0 / 3.0) * fn * octagon;
    if (fill <= 0.0) return;
    vec4 candidate = vec4(xy, fill, fn);
    vsao_listCorner(0, candidate, sums);
    vsao_listCorner(1, candidate, sums);
    vsao_listCorner(2, candidate, sums);
    vsao_listCorner(3, candidate, sums);
    vsao_listCorner(4, candidate, sums);
    vsao_listCorner(5, candidate, sums);
    vsao_listCorner(6, candidate, sums);
    vsao_listCorner(7, candidate, sums);
    sums.corners++;
}

// Adds the blocks of one ship.
void vsao_addShip(VsaoShip ship, vec3 rel, ivec3 renderOrigin, vec3 normal, int pass, inout VsaoSums sums) {
    vec3 p = vsao_onGrid(ship, rel, renderOrigin);
    vec3 n = vsao_toShip(ship.turn, normal);
    vec3 u, v;
    vsao_faceAxes(n, u, v);
    ivec3 first, last;
    vsao_range(ship, p, n, u, v, 0.0, first, last);
    int have = -1;
    uvec4 blocks = uvec4(0u);
    // One loop, not three: the driver keeps less of what is in it.
    ivec3 block = first;
    if (any(greaterThan(first, last))) return;
    while (true) {
        int texel = vsao_texel(ship, block);
        if (texel != have) {
            blocks = texelFetch(u_VsShipOccluders, texel);
            have = texel;
        }
        int layer = block.y & 3;
        uint row = layer == 0 ? blocks.x : layer == 1 ? blocks.y : layer == 2 ? blocks.z : blocks.w;
        if (((row >> uint((block.x & 7) | ((block.z & 3) << 3))) & 1u) != 0u) {
            bool kept = true;
            // What is left of a ship that is part way through a portal.
            for (int i = 0; i < ship.cutCount && kept; i++) {
                vec4 cut = uintBitsToFloat(texelFetch(u_VsShipOccluders, ship.cuts + i));
                kept = dot(cut.xyz, vec3(block)) + cut.w >= 0.0;
            }
            vec3 d = vec3(block) - p;
            if (kept) vsao_addVoxel(vec2(dot(d, u), dot(d, v)), dot(d, n), ship.strength, pass, sums);
        }
        if (++block.x <= last.x) continue;
        block.x = first.x;
        if (++block.z <= last.z) continue;
        block.z = first.z;
        if (++block.y > last.y) break;
    }
}

// The AO multiplier in [0.4, 1] for a summed occlusion. Vanilla's range. Smooth AO averages four samples per vertex
// -- the cell in front of the face, always open for a visible face, the two sides and the corner -- with a solid one
// counting 0.2: one occluder (a third of full occlusion here) gives 0.8, the worst case 0.4. Mapping onto [0.2, 1]
// made a ship a third darker than the same block in the world, which read as a halo around any ship standing
// against a wall.
float vsao_multiplier(float occlusion) {
    return mix(0.4, 1.0, 1.0 - clamp(occlusion, 0.0, 1.0));
}

// The AO at a point by the ships that vsao_shipsNear found.
float vsao_ao(uvec3 ships, vec3 rel, ivec3 renderOrigin, vec3 normal, int selfShip) {
    if (ships.z == 0u) return 1.0;
    // Past 32 of them a bit is for as many as it takes: one that turns out not to be near adds nothing.
    int each = (int(ships.y) + 31) >> 5;
    VsaoSums sums;
    sums.occlusion = 0.0;
    sums.corners = 0;
    sums.done = 0;
    for (int i = 0; i < VSAO_CORNERS; i++) {
        sums.corner[i] = vec4(0.0);
        sums.weight[i] = 0.0;
    }
    int pass = VSAO_SUM;
    while (true) {
        int entry = int(ships.x);
        for (uint left = ships.z; left != 0u; left >>= 1u, entry += each) {
            if ((left & 1u) == 0u) continue;
            for (int k = entry; k < min(entry + each, int(ships.x + ships.y)); k++) {
                VsaoShip ship = vsao_ship(vsao_listed(k));
                // What a ship's own blocks do to it is baked into its mesh.
                if (ship.index != selfShip) vsao_addShip(ship, rel, renderOrigin, normal, pass, sums);
            }
        }
        if (pass != VSAO_WEIGH) {
            // No corner to fill, or dark as it gets.
            if (sums.corners <= sums.done || sums.occlusion >= 1.0) break;
            pass = VSAO_WEIGH;
            continue;
        }
        vsao_fillCorner(0, sums);
        vsao_fillCorner(1, sums);
        vsao_fillCorner(2, sums);
        vsao_fillCorner(3, sums);
        vsao_fillCorner(4, sums);
        vsao_fillCorner(5, sums);
        vsao_fillCorner(6, sums);
        vsao_fillCorner(7, sums);
        if (sums.occlusion >= 1.0 || sums.corners <= sums.done + VSAO_CORNERS) break;
        sums.done += VSAO_CORNERS;
        sums.corners = 0;
        pass = VSAO_LIST;
    }
    return vsao_multiplier(sums.occlusion);
}

#ifdef VS_AO_VERTEX
// ===== vertex stage =======================================================================================

// Whether a ship has a block that can shade any point of a triangle with a corner here.
bool vsao_near(VsaoShip ship, vec3 rel, ivec3 renderOrigin, vec3 normal) {
    vec3 n = vsao_toShip(ship.turn, normal);
    vec3 u, v;
    vsao_faceAxes(n, u, v);
    ivec3 first, last;
    vsao_range(ship, vsao_onGrid(ship, rel, renderOrigin), n, u, v, VSAO_TRIANGLE * ship.perBlock, first, last);
    if (any(greaterThan(first, last))) return false;
    // Texel by texel, with the bits of the blocks in the range in each of its rows.
    for (int y = first.y >> 2; y <= last.y >> 2; y++) {
        for (int z = first.z >> 2; z <= last.z >> 2; z++) {
            for (int x = first.x >> 3; x <= last.x >> 3; x++) {
                ivec3 low = max(first - ivec3(x << 3, y << 2, z << 2), ivec3(0));
                ivec3 high = min(last - ivec3(x << 3, y << 2, z << 2), ivec3(7, 3, 3));
                uint row = (0xFFu >> uint(7 - high.x)) & (0xFFu << uint(low.x));
                uint rows = (0xFFFFFFFFu >> uint(24 - (high.z << 3))) & (0xFFFFFFFFu << uint(low.z << 3));
                uint mask = (row * 0x01010101u) & rows;
                uvec4 blocks = texelFetch(u_VsShipOccluders, vsao_texel(ship, ivec3(x << 3, y << 2, z << 2)));
                uint found = 0u;
                if (low.y == 0) found |= blocks.x;
                if (low.y <= 1 && high.y >= 1) found |= blocks.y;
                if (low.y <= 2 && high.y >= 2) found |= blocks.z;
                if (high.y == 3) found |= blocks.w;
                if ((found & mask) != 0u) return true;
            }
        }
    }
    return false;
}

// The ships that can shade a triangle with a corner here: where in the list they start, how many there are, and a bit for
// each that has a block near. rel: the vertex from renderOrigin. selfShip: the ship being drawn, or -1 for the world.
uvec3 vsao_shipsNear(vec3 rel, ivec3 renderOrigin, vec3 normal, int selfShip) {
    ivec2 list = vsao_listAt(rel, renderOrigin);
    int each = (list.y + 31) >> 5;
    uint near = 0u;
    for (int k = 0; k < list.y; k++) {
        uint bit = 1u << uint(k / each);
        if ((near & bit) != 0u) continue;
        VsaoShip ship = vsao_ship(vsao_listed(list.x + k));
        if (ship.index != selfShip && vsao_near(ship, rel, renderOrigin, normal)) near |= bit;
    }
    return uvec3(uvec2(list), near);
}

#ifdef VS_AO_NO_VARYINGS
float vsao_vertexAo(vec3 rel, ivec3 renderOrigin, vec3 normal, int selfShip) {
    if (u_VsShipOccluderCount == 0) return 1.0;
    return vsao_ao(vsao_shipsNear(rel, renderOrigin, normal, selfShip), rel, renderOrigin, normal, selfShip);
}
#else
flat out uvec3 v_VsAoShips;

// shaded: whether the face takes ship AO at all.
void vsao_emit(bool shaded, vec3 rel, ivec3 renderOrigin, vec3 normal, int selfShip) {
    v_VsAoShips = shaded && u_VsShipOccluderCount > 0 ? vsao_shipsNear(rel, renderOrigin, normal, selfShip) : uvec3(0u);
}
#endif

#else
// ===== fragment stage =====================================================================================

flat in uvec3 v_VsAoShips;

// Ship AO multiplier in [0.4, 1] for this fragment; the arguments as in the vertex stage.
float vsao_shipAo(vec3 rel, ivec3 renderOrigin, vec3 normal, int selfShip) {
    return vsao_ao(v_VsAoShips, rel, renderOrigin, normal, selfShip);
}
#endif
// ===== end ship AO =======================================================================================
