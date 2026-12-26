// A ship's own shade, on its own block grid (VsShipShade): how much sky light the ship keeps from every cell of the box
// around it, by vanilla's rules, as if there were nothing else in the world. The box is a cell larger than the ship on every
// side and turns and moves with it, so only a change of its blocks or of its tilt changes what is in it.
//
// Every dispatch covers all ships being redone, one workgroup per tile: 256 cells (or words of output) of one ship.

#ifndef VS_TOPS_ACCESS
#define VS_TOPS_ACCESS readonly
#endif

struct VsShade {
    ivec4 dims;     // box size in cells; .w: first word of its blocks
    ivec4 starts;   // first cell of its working light; first word of its output; how much wider the box is than the ship; its first top
    vec4 up;        // the world's up in the ship's axes, unit length
    ivec4 flatMap;  // size of its shadow's map in cells; first cell of the working light; first word of the output (vs_shade_flat.comp)
    vec4 flatX, flatY;  // the map's directions, level, in the ship's axes
};
layout(std430, binding = 0) readonly buffer VsShades     { VsShade vs_shades[]; };
layout(std430, binding = 1) readonly buffer VsShadeTiles { ivec2 vs_shadeTiles[]; };   // ship, first cell or word
layout(std430, binding = 2) readonly buffer VsShadeBlocks { uint vs_shadeBlocks[]; };   // four cells a word
layout(std430, binding = 3) buffer VsShadeSrc { uint vs_shadeSrc[]; };
layout(std430, binding = 4) buffer VsShadeDst { uint vs_shadeDst[]; };
// How high the topmost thing of the ship is that stops light, seen from above: the map of its shadow with u_Tops by u_Tops to a cell,
// heights along the world's up from the middle of the box (vs_shade_tops.comp).
layout(std430, binding = 6) VS_TOPS_ACCESS buffer VsShadeTops { float vs_shadeTops[]; };
uniform int u_Tops;

// Sky light in 16ths of a level, as in the world's flood; this for a cell of hull.
const uint VS_SHADE_HULL = 0xFFFFu;
const uint VS_SHADE_FULL = 240u;
// In a cell of lamplight, that it is hull.
const uint VS_LAMP_HULL = 0x80000000u;

int vs_shadeIndex(ivec3 c, ivec3 dims) { return c.x + dims.x * (c.z + dims.z * c.y); }
ivec3 vs_shadeCell(int i, ivec3 dims) {
    int layer = dims.x * dims.z;
    int y = i / layer, r = i - y * layer;
    return ivec3(r % dims.x, y, r / dims.x);
}

// What light cannot cross in a box cell, as VsShipVoxelCache has it for the ship's own cells: a bit per face, and one for hull.
const uint VS_BLOCK_HULL = 64u;
uint vs_shadeBlock(VsShade s, ivec3 c) {
    ivec3 size = s.dims.xyz - 2 * s.starts.z;
    c -= s.starts.z;
    if (any(lessThan(c, ivec3(0))) || any(greaterThanEqual(c, size))) return 0u;
    int i = vs_shadeIndex(c, size);
    return (vs_shadeBlocks[s.dims.w + (i >> 2)] >> uint((i & 3) << 3)) & 0xFFu;
}

// The bit of the face a step along an axis leaves through; the next cell's it comes in by is the other of the two.
uint vs_faceBit(int axis, int dir) {
    return 1u << uint(axis * 2 + (dir > 0 ? 0 : 1));
}

// Whether the line from a point straight up meets nothing of the ship. The point can be outside the box.
bool vs_clearAbove(VsShade s, vec3 from) {
    vec3 up = mix(s.up.xyz, vec3(1.0e-7), lessThan(abs(s.up.xyz), vec3(1.0e-7)));
    vec3 size = vec3(s.dims.xyz);
    if (any(lessThan(from, vec3(0.0))) || any(greaterThanEqual(from, size))) {
        vec3 a = -from / up, b = (size - from) / up;
        vec3 enter = min(a, b), leave = max(a, b);
        float t = max(enter.x, max(enter.y, enter.z));
        if (t < 0.0 || t >= min(leave.x, min(leave.y, leave.z))) return true;
        // The box's outer cells are empty, so it does not matter which of them this comes out in.
        from = clamp(from + up * t, vec3(1.0e-4), size - 1.0e-4);
    }
    ivec3 cell = ivec3(floor(from));
    ivec3 dir = ivec3(sign(up));
    vec3 perCell = abs(1.0 / up);
    vec3 next = (vec3(cell) + max(vec3(dir), vec3(0.0)) - from) / up;
    int most = s.dims.x + s.dims.y + s.dims.z;
    uint block = vs_shadeBlock(s, cell);
    for (int i = 0; i < most; i++) {
        int axis = next.x < next.y ? (next.x < next.z ? 0 : 2) : (next.y < next.z ? 1 : 2);
        cell[axis] += dir[axis];
        next[axis] += perCell[axis];
        if ((block & vs_faceBit(axis, dir[axis])) != 0u) return false;
        if (cell[axis] < 0 || cell[axis] >= s.dims[axis]) return true;
        block = vs_shadeBlock(s, cell);
        if ((block & vs_faceBit(axis, -dir[axis])) != 0u) return false;
    }
    return true;
}

// The same for one of the many places that vs_direct asks about: all of them look the same way, so what is topmost there tells.
// To an eighth of a block or so.
bool vs_clearByTops(VsShade s, vec3 from) {
    vec3 p = from - 0.5 * vec3(s.dims.xyz);
    ivec2 at = ivec2(floor((vec2(dot(p, s.flatX.xyz), dot(p, s.flatY.xyz)) + 0.5 * vec2(s.flatMap.xy)) * float(u_Tops)));
    ivec2 size = s.flatMap.xy * u_Tops;
    if (any(lessThan(at, ivec2(0))) || any(greaterThanEqual(at, size))) return true;
    return vs_shadeTops[s.starts.w + at.x + size.x * at.y] <= dot(p, s.up.xyz);
}

uniform int u_Rays;

// The sky light straight into the square around `centre` that `a` and `b` span, in 16ths of a level.
float vs_direct(VsShade s, vec3 centre, vec3 a, vec3 b) {
    // Most are all clear or all shut, and blocks are as wide as cells: when the middle and the corners agree so does the rest.
    int clear = vs_clearByTops(s, centre) ? 1 : 0;
    for (int k = 0; k < 4; k++) {
        if (vs_clearByTops(s, centre + (float(k & 1) - 0.5) * 0.96 * a + (float(k >> 1) - 0.5) * 0.96 * b)) clear++;
    }
    float closed = 1.0 - float(clear) / 5.0;
    if (clear != 0 && clear != 5) {
        // Scattered so that no two are in line: hulls have straight edges, and as one turned over a grid of places it took them a
        // whole row at a time, and all the shade that comes from there jumped with it.
        clear = 0;
        for (int k = 0; k < u_Rays; k++) {
            if (vs_clearByTops(s, centre + ((float(k) + 0.5) / float(u_Rays) - 0.5) * a
                + (fract((float(k) + 0.5) * 0.61803399) - 0.5) * b)) clear++;
        }
        closed = 1.0 - float(clear) / float(u_Rays);
    }
    // Little closed costs a share of one level, which is what the cell beside gives it anyway, and the rest goes as it closes.
    return max(0.0, float(VS_SHADE_FULL) - 16.0 * (closed + 14.0 * closed * closed * closed));
}
