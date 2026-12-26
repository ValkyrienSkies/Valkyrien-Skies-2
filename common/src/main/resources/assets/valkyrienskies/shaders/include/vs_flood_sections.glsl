// The compute flood's sections (VsWorldFromShipLightStorage), as the chunk fragment shaders and shader packs'
// terrain programs (IrisTerrainLightingShader) read them: the section LUT, the blocker bits, ship light, and the
// deficit planes -- the world block and sky light ships take away. Each section is 18^3 cells, its 16^3 plus a
// one-cell border, with a cell's index x + 18 * z + 324 * y.
uniform usamplerBuffer u_VsWorldFromShipSections;
uniform usamplerBuffer u_VsWorldFromShipLut;

// Must match VsWorldFromShipLightStorage's packed layout.
const uint VSF_SECTION_SIZE_INTS = 6015u; // solid bits, ship light, world light deficit (VsWorldFromShipLightStorage)
const uint VSF_DEFICIT_START_INTS = 1641u;
const uint VSF_SKY_DEFICIT_START_INTS = 3099u;
const uint VSF_COVERAGE_START_INTS = 4557u;
const uint VSF_LIGHT_START_INTS = 183u;

// One level of the section LUT: the entry for coord in the table at base. False when coord is outside it.
bool vsf_lut(uint base, int coord, out uint next) {
    int start = int(texelFetch(u_VsWorldFromShipLut, int(base)).r);
    uint size = texelFetch(u_VsWorldFromShipLut, int(base) + 1).r;
    int index = coord - start;
    if (index < 0 || index >= int(size)) return false;
    next = texelFetch(u_VsWorldFromShipLut, int(base + 2u + uint(index))).r;
    return true;
}

// The first int of a tracked section in u_VsWorldFromShipSections, by its section coordinates.
bool vsf_section(ivec3 sectionPos, out uint sectionOffset) {
    uint first;
    if (!vsf_lut(0u, sectionPos.y, first) || first == 0u) return false;
    uint second;
    if (!vsf_lut(first, sectionPos.x, second) || second == 0u) return false;
    uint index;
    if (!vsf_lut(second, sectionPos.z, index) || index == 0u) return false;
    sectionOffset = (index - 1u) * VSF_SECTION_SIZE_INTS;
    return true;
}

/** True when the packed blocker bitmap marks this voxel opaque (a ship voxel or world terrain). */
bool vsf_solidAt(uint sectionOffset, ivec3 blockInSection) {
    uint bitOffset = uint(blockInSection.x)
        + uint(blockInSection.z) * 18u
        + uint(blockInSection.y) * 324u;
    uint word = texelFetch(u_VsWorldFromShipSections, int(sectionOffset + (bitOffset >> 5u))).r;
    return (word & (1u << (bitOffset & 31u))) != 0u;
}

float vsf_lightAt(uint sectionOffset, ivec3 blockInSection) {
    uint byteOffset = uint(blockInSection.x)
        + uint(blockInSection.z) * 18u
        + uint(blockInSection.y) * 324u;
    uint raw = texelFetch(u_VsWorldFromShipSections,
        int(sectionOffset + VSF_LIGHT_START_INTS + (byteOffset >> 2u))).r;
    // The whole byte, in 16ths of a level. This is a second copy of the world shader's sampler and it
    // was left masking 4 bits when the pack pass moved to 16ths, so every ship-on-ship flood read was
    // taking the low nibble of a fixed-point value -- near zero for anything close to a whole level.
    return float((raw >> ((byteOffset & 3u) << 3u)) & 0xFFu) * (1.0 / 16.0);
}

// Trilinearly sampled flooded light, or -1 when this fragment sits outside every tracked section.
// The caller must leave the emitter field alone in that case rather than gate it to zero: "no data"
// means the flood simply never covered here, not that the spot is dark.
float vsf_floodTrilinear(vec3 worldPos) {
    vec3 p = worldPos - 0.5;              // grid values live at cell centres
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);

    ivec3 baseSection = base >> 4;
    uint baseOffset;
    if (!vsf_section(baseSection, baseOffset)) return -1.0;

    // SOLID taps are dropped and the rest renormalised. A fragment sits ON a block face, so half its
    // taps land inside the block behind it; averaging those in would halve the value at every lit
    // surface and the gate would then eat light that belongs there. Excluding them by the blocker
    // bitmap — rather than by "the tap read zero", which was the earlier rule — keeps genuinely dark
    // air taps in the average, so light still falls off and still stops at walls. Dropping zero taps
    // instead let a single lit tap carry a shadowed fragment, which leaked light around corners.
    float acc = 0.0;
    float weight = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 step = ivec3(i & 1, (i >> 1) & 1, (i >> 2) & 1);
        vec3 w3 = mix(vec3(1.0) - f, f, vec3(step));
        float w = w3.x * w3.y * w3.z;
        if (w <= 0.0) continue;
        ivec3 c = base + step;
        uint offset = baseOffset;
        // All eight taps usually land in one section; only re-walk the LUT when one doesn't.
        if ((c >> 4) != baseSection && !vsf_section(c >> 4, offset)) continue;
        ivec3 inSection = (c & 15) + 1;
        if (vsf_solidAt(offset, inSection)) continue;
        acc += w * vsf_lightAt(offset, inSection);
        weight += w;
    }
    // Every tap opaque: the fragment is buried, so there is no light here.
    return weight > 0.0 ? acc / weight : 0.0;
}

// One cell of the deficit planes: the block (.x) and sky (.y) light ships take away there, in levels, and how
// blocked the cell is -- 2 for terrain, else up to 1 by the ship hull's share of it. False when no tracked section holds it.
bool vsf_deficitCell(ivec3 cell, out vec2 deficit, out float blocked) {
    deficit = vec2(0.0);
    blocked = 0.0;
    uint offset;
    if (!vsf_section(cell >> 4, offset)) return false;
    ivec3 inSection = (cell & 15) + 1;
    uint bit = uint(inSection.x) + uint(inSection.z) * 18u + uint(inSection.y) * 324u;
    if (vsf_solidAt(offset, inSection)) {
        blocked = 2.0;
        return true;
    }
    uint shift = (bit & 3u) << 3u;
    uint block = texelFetch(u_VsWorldFromShipSections, int(offset + VSF_DEFICIT_START_INTS + (bit >> 2u))).r;
    uint sky = texelFetch(u_VsWorldFromShipSections, int(offset + VSF_SKY_DEFICIT_START_INTS + (bit >> 2u))).r;
    uint coverage = (texelFetch(u_VsWorldFromShipSections, int(offset + VSF_COVERAGE_START_INTS + (bit >> 3u))).r
        >> ((bit & 7u) << 2u)) & 15u;
    deficit = vec2(float((block >> shift) & 0xFFu), float((sky >> shift) & 0xFFu)) * (1.0 / 16.0);
    // Blocked from where the flood starts to charge for hull (VS_COVERAGE_FREE, an eighth full) and wholly so by a
    // quarter: light has paid for the hull on its way into the cell, so what such a cell holds is darker than the air
    // in it. Counting it by its plain share left bands of that along a turned ship's faces.
    blocked = clamp((float(coverage) - 1.0) * (1.0 / 3.0), 0.0, 1.0);
    return true;
}

// The weights of three cells in a row for a point f of the way through the middle one: like vanilla's, (1 - f, 1, f) / 2, which
// is what averaging a corner's cells and blending between corners comes to, but without its kinks at every block's edge.
// Those lined up into a grid of creases across a ship's shadow, which stood still while the ship moved.
vec3 vsf_smoothWeights(float f) {
    return vec3(0.5 * (1.0 - f) * (1.0 - f), 0.5 + f * (1.0 - f), 0.5 * f * f);
}

// One face corner's average of the four cells touching it: the face's own front cell, the side cell along each
// face axis, and the diagonal cell, which is left out (the side cell stands in) when both sides are blocked.
vec2 vsf_deficitCorner(vec2 centre, vec2 sideI, float blockedI, vec2 sideJ, float blockedJ, vec2 diagonal) {
    vec2 corner = mix(diagonal, sideI, min(blockedI, blockedJ));
    return (centre + sideI + sideJ + corner) * 0.25;
}

// The world block (.x) and sky (.y) light ships take away at a point on a face, in levels, smoothed exactly as
// vanilla smooths light: each corner of the face averages the four cells in front of it that touch the corner, a
// blocked cell standing in with the face's own front cell (vanilla substitutes the centre's light for an opaque
// neighbour) and the diagonal cell left out when both sides are blocked, and the face blends between its
// corners. Smoothing is linear, so vanilla's smooth light less this is vanilla's smoothing of the light that ships
// leave -- the same shading a world block in the ship's place would give, not a sharper or wider one.
//
// That goes for light with no hull right at the face. Sky light, and all light where hull reaches in front of the face,
// is a weighted mean of the same cells instead (vsf_smoothWeights), with every weight continuous across the faces' edges:
// over open ground vanilla's own sky light is flat, so there is nothing to match but the shadow of the ship, which moves
// and is not lined up with the blocks. Under a hull, as on the water a ship floats in, all nine cells are blocked, and
// standing in with the front cell's value gave every block of the surface its own flat shade, with hard edges between.
// Terrain never counts. Hull counts by how much of what is over the point is hull: beside a hull, what is inside it says
// nothing about the light here, but under it, that is the shadow.
vec2 vsf_deficitVanilla(vec3 worldPos, vec3 normal) {
    vec3 a = abs(normal);
    int axis = a.x >= a.y && a.x >= a.z ? 0 : (a.y >= a.z ? 1 : 2);
    int iAxis = axis == 0 ? 1 : 0;
    int jAxis = axis == 2 ? 1 : 2;
    // The cell in front of the face, or the one the face is in when that is not on its edge, as for the surface of water:
    // where a hull sits right over it, that is where the light under the hull is. Vanilla takes light from there as well.
    ivec3 front = ivec3(floor(worldPos + normal * 0.03));
    ivec3 ei = ivec3(0);
    ivec3 ej = ivec3(0);
    ei[iAxis] = 1;
    ej[jAxis] = 1;
    vec2 f = vec2(fract(worldPos[iAxis]), fract(worldPos[jAxis]));

    // The 3x3 cells in front, named by their offset along i then j (m = -1, z = 0, p = +1). Named rather than
    // an array filled in a loop: the compiler keeps a loop around this many buffer fetches rolled, and the
    // array then lives in local memory.
    vec2 vmm, vzm, vpm, vmz, vzz, vpz, vmp, vzp, vpp;
    float bmm, bzm, bpm, bmz, bzz, bpz, bmp, bzp, bpp;
    bool any = vsf_deficitCell(front - ei - ej, vmm, bmm);
    any = vsf_deficitCell(front - ej, vzm, bzm) || any;
    any = vsf_deficitCell(front + ei - ej, vpm, bpm) || any;
    any = vsf_deficitCell(front - ei, vmz, bmz) || any;
    any = vsf_deficitCell(front, vzz, bzz) || any;
    any = vsf_deficitCell(front + ei, vpz, bpz) || any;
    any = vsf_deficitCell(front - ei + ej, vmp, bmp) || any;
    any = vsf_deficitCell(front + ej, vzp, bzp) || any;
    any = vsf_deficitCell(front + ei + ej, vpp, bpp) || any;
    if (!any) return vec2(0.0);
    vec3 wi = vsf_smoothWeights(f.x), wj = vsf_smoothWeights(f.y);
    // Openness of each cell to light in general: none in terrain. Named by j, then i.
    vec3 airM = vec3(lessThan(vec3(bmm, bzm, bpm), vec3(1.5)));
    vec3 airZ = vec3(lessThan(vec3(bmz, bzz, bpz), vec3(1.5)));
    vec3 airP = vec3(lessThan(vec3(bmp, bzp, bpp), vec3(1.5)));
    vec3 hullM = airM * vec3(bmm, bzm, bpm), hullZ = airZ * vec3(bmz, bzz, bpz), hullP = airP * vec3(bmp, bzp, bpp);
    float air = wj.x * dot(wi, airM) + wj.y * dot(wi, airZ) + wj.z * dot(wi, airP);
    float hull = air > 0.0 ? (wj.x * dot(wi, hullM) + wj.y * dot(wi, hullZ) + wj.z * dot(wi, hullP)) / air : 0.0;
    float beside = 1.0 - smoothstep(0.5, 1.0, hull);
    vec3 openM = airM - beside * hullM, openZ = airZ - beside * hullZ, openP = airP - beside * hullP;
    // A diagonal cell counts only as far as one of the cells beside it is open: light does not come around a corner.
    openM.x *= max(openM.y, openZ.x); openM.z *= max(openM.y, openZ.z);
    openP.x *= max(openP.y, openZ.x); openP.z *= max(openP.y, openZ.z);
    openM *= wi * wj.x; openZ *= wi * wj.y; openP *= wi * wj.z;
    float open = dot(openM + openZ + openP, vec3(1.0));
    vec2 smoothed = open <= 0.0 ? vzz : (vmm * openM.x + vzm * openM.y + vpm * openM.z + vmz * openZ.x + vzz * openZ.y
        + vpz * openZ.z + vmp * openP.x + vzp * openP.y + vpp * openP.z) / open;
    // Block light changes over to that as hull comes near.
    float byHull = smoothstep(0.0, 0.25, hull);
    if (byHull >= 1.0) return smoothed;

    bmm = min(bmm, 1.0); bzm = min(bzm, 1.0); bpm = min(bpm, 1.0); bmz = min(bmz, 1.0); bzz = min(bzz, 1.0);
    bpz = min(bpz, 1.0); bmp = min(bmp, 1.0); bzp = min(bzp, 1.0); bpp = min(bpp, 1.0);
    vec2 centre = vzz;
    if (bzz > 0.0) {
        // The front cell itself is partly hull, as it is all along a turned ship's own faces: the open cell beyond it
        // stands in, or the face turns dark in stripes wherever it passes through a cell. Not when that one is blocked
        // too -- then the hull is something over the face, and the dark is its shadow.
        ivec3 outward = ivec3(0);
        outward[axis] = normal[axis] < 0.0 ? -1 : 1;
        vec2 beyond;
        float blockedBeyond;
        if (vsf_deficitCell(front + outward, beyond, blockedBeyond)) {
            centre = mix(centre, beyond, bzz * (1.0 - blockedBeyond));
        }
    }
    vmm = mix(vmm, centre, bmm); vzm = mix(vzm, centre, bzm); vpm = mix(vpm, centre, bpm);
    vmz = mix(vmz, centre, bmz); vpz = mix(vpz, centre, bpz);
    vmp = mix(vmp, centre, bmp); vzp = mix(vzp, centre, bzp); vpp = mix(vpp, centre, bpp);

    // Each face corner: its two side cells, and the diagonal cell between them.
    vec2 c00 = vsf_deficitCorner(centre, vmz, bmz, vzm, bzm, vmm);
    vec2 c10 = vsf_deficitCorner(centre, vpz, bpz, vzm, bzm, vpm);
    vec2 c01 = vsf_deficitCorner(centre, vmz, bmz, vzp, bzp, vmp);
    vec2 c11 = vsf_deficitCorner(centre, vpz, bpz, vzp, bzp, vpp);
    float block = mix(mix(c00.x, c10.x, f.x), mix(c01.x, c11.x, f.x), f.y);
    return vec2(mix(block, smoothed.x, byHull), smoothed.y);
}

// Three cells in a row along x, of a plane that packs `bits` to a cell, from cell k of a section on.
uint vsf_row(uint plane, uint k, uint bits) {
    uint at = k * bits;
    uint word = plane + (at >> 5u);
    uint shift = at & 31u;
    uint row = texelFetch(u_VsWorldFromShipSections, int(word)).r >> shift;
    if (shift + 3u * bits > 32u) row |= texelFetch(u_VsWorldFromShipSections, int(word + 1u)).r << (32u - shift);
    return row;
}

// What a cell wholly filled by hull still counts for: nothing beside any open cell, but where hull is all there is, the
// light in it is the answer, and it comes in gradually.
const float VSF_BLOCKED_WEIGHT = 0.01;

// The world block (.x) and sky (.y) light ships take away at a point on a SHIP's face, in levels.
//
// vsf_deficitVanilla is for faces on the block grid: it picks the cell in front of the face and settles everything from
// there. A turned or shifted ship's face runs through cells at an angle, and each time it passed into another front
// cell the light jumped, in hard-edged wedges across the ship's walls. So nothing here is picked. It is one weighted
// mean over the cells around the point half a block out of the face, every weight continuous in where that point is:
//   * vsf_smoothWeights along each axis;
//   * none for cells behind the face, so what is on the other side of a wall stays there;
//   * none for terrain, and next to none for hull, as for world faces.
vec2 vsf_deficitShip(vec3 worldPos, vec3 normal) {
    vec3 p = worldPos + normal * 0.5;
    ivec3 cell = ivec3(floor(p));
    uint offset;
    // A section holds a border of one cell, so the cell's own section has all 27.
    if (!vsf_section(cell >> 4, offset)) return vec2(0.0);
    uvec3 low = uvec3(cell & 15);
    uint first = low.x + low.z * 18u + low.y * 324u;

    // Most faces have no deficit near them, and are done after this. Named rows rather than an array: indexed in a loop,
    // the array would live in local memory.
    uvec2 r0, r1, r2, r3, r4, r5, r6, r7, r8;
    #define VSF_DEFICIT_ROW(row, iy, iz) row = uvec2( \
        vsf_row(offset + VSF_DEFICIT_START_INTS, first + iy * 324u + iz * 18u, 8u), \
        vsf_row(offset + VSF_SKY_DEFICIT_START_INTS, first + iy * 324u + iz * 18u, 8u)) & 0xFFFFFFu;
    VSF_DEFICIT_ROW(r0, 0u, 0u) VSF_DEFICIT_ROW(r1, 0u, 1u) VSF_DEFICIT_ROW(r2, 0u, 2u)
    VSF_DEFICIT_ROW(r3, 1u, 0u) VSF_DEFICIT_ROW(r4, 1u, 1u) VSF_DEFICIT_ROW(r5, 1u, 2u)
    VSF_DEFICIT_ROW(r6, 2u, 0u) VSF_DEFICIT_ROW(r7, 2u, 1u) VSF_DEFICIT_ROW(r8, 2u, 2u)
    uvec2 found = r0 | r1 | r2 | r3 | r4 | r5 | r6 | r7 | r8;
    if ((found.x | found.y) == 0u) return vec2(0.0);

    vec3 f = p - vec3(cell);
    vec3 wx = vsf_smoothWeights(f.x);
    vec3 wy = vsf_smoothWeights(f.y);
    vec3 wz = vsf_smoothWeights(f.z);
    float ahead = dot(vec3(cell) + 0.5 - worldPos, normal) + 0.5;
    vec2 acc = vec2(0.0);
    float weight = 0.0;
    #define VSF_ADD_ROW(row, iy, iz) { \
        uint k = first + iy * 324u + iz * 18u; \
        uint solid = vsf_row(offset, k, 1u); \
        uint hull = vsf_row(offset + VSF_COVERAGE_START_INTS, k, 4u); \
        vec3 open = 1.0 - clamp((vec3((uvec3(hull) >> uvec3(0u, 4u, 8u)) & 15u) - 1.0) * (1.0 / 3.0), 0.0, 1.0); \
        vec3 w = wx * (wy[iy] * wz[iz]) * mix(vec3(VSF_BLOCKED_WEIGHT), vec3(1.0), open) \
            * (1.0 - vec3((uvec3(solid) >> uvec3(0u, 1u, 2u)) & 1u)) \
            * clamp(ahead + dot(vec2(iy, iz) - 1.0, normal.yz) + vec3(-1.0, 0.0, 1.0) * normal.x, 0.0, 1.0); \
        acc += vec2(dot(w, vec3((uvec3(row.x) >> uvec3(0u, 8u, 16u)) & 0xFFu)), \
                    dot(w, vec3((uvec3(row.y) >> uvec3(0u, 8u, 16u)) & 0xFFu))); \
        weight += w.x + w.y + w.z; \
    }
    VSF_ADD_ROW(r0, 0u, 0u) VSF_ADD_ROW(r1, 0u, 1u) VSF_ADD_ROW(r2, 0u, 2u)
    VSF_ADD_ROW(r3, 1u, 0u) VSF_ADD_ROW(r4, 1u, 1u) VSF_ADD_ROW(r5, 1u, 2u)
    VSF_ADD_ROW(r6, 2u, 0u) VSF_ADD_ROW(r7, 2u, 1u) VSF_ADD_ROW(r8, 2u, 2u)
    return weight > 0.0 ? acc / (weight * 16.0) : vec2(0.0);
}

// Flooded ship light at a point on a ship's face, in levels: vsf_floodTrilinear half a block out of it, from the section
// vsf_deficitShip already reads.
float vsf_floodShip(vec3 worldPos, vec3 normal) {
    vec3 p = worldPos + normal * 0.5;
    ivec3 cell = ivec3(floor(p));
    uint offset;
    if (!vsf_section(cell >> 4, offset)) return 0.0;
    vec3 q = p - 0.5;
    ivec3 base = ivec3(floor(q));
    vec3 f = q - vec3(base);
    uvec3 low = uvec3((cell & 15) + base - cell + 1);
    uint first = low.x + low.z * 18u + low.y * 324u;
    float acc = 0.0;
    float weight = 0.0;
    #define VSF_LIGHT_ROW(iy, iz, wyz) { \
        uint k = first + iy * 324u + iz * 18u; \
        uint solid = vsf_row(offset, k, 1u); \
        uint light = vsf_row(offset + VSF_LIGHT_START_INTS, k, 8u); \
        vec2 w = vec2(1.0 - f.x, f.x) * (wyz) * (1.0 - vec2((uvec2(solid) >> uvec2(0u, 1u)) & 1u)); \
        acc += dot(w, vec2((uvec2(light) >> uvec2(0u, 8u)) & 0xFFu)); \
        weight += w.x + w.y; \
    }
    VSF_LIGHT_ROW(0u, 0u, (1.0 - f.y) * (1.0 - f.z))
    VSF_LIGHT_ROW(0u, 1u, (1.0 - f.y) * f.z)
    VSF_LIGHT_ROW(1u, 0u, f.y * (1.0 - f.z))
    VSF_LIGHT_ROW(1u, 1u, f.y * f.z)
    return weight > 0.0 ? acc / (weight * 16.0) : 0.0;
}
