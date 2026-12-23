// ===== Ship AO ===========================================================================================
// Ship AO for the VS chunk shaders and, through IrisTerrainLightingShader, shader packs' terrain programs. Both
// stages import this file: the vertex shader with VS_AO_VERTEX defined, the fragment shader without. Optional
// defines: VS_AO_MERGE_FAST and VS_NO_AO_MERGE (VSGameConfig.shipAoMerging), VS_AO_LOD_DITHER (the LOD transition,
// see "Distance tiers" below), VS_AO_NO_VARYINGS (vertex stage only: no varyings, just vsao_vertexAo).
//
// Each ship voxel casts an octagonal tent built from |x|, |y| and |x|+|y|, where (x, y) is the voxel's
// offset from the surface point in the face plane, measured in the voxel's own ship frame. x and y are
// linear across a triangle, so the vertex sends (x+y, x-y) and the fragment takes
// max(|x+y|, |x-y|) = |x|+|y| itself. The tent's creases stay sharp wherever they cross a triangle,
// instead of being flattened by interpolating a per-vertex AO value.
//
// Interpolating (x+y, x-y) only works if all three vertices measure from the same point, and a fragment
// sums many voxels. So the varying is not per voxel: it is the vertex's position in one SHIP's lattice,
// measured from that ship's first voxel. Every vertex agrees on that anchor, and every voxel of the ship
// sits at an integer lattice offset from it, so the fragment gets each voxel's (x+y, x-y) by adding the
// offset. Which offsets are occupied cannot be interpolated, so the provoking vertex packs a 6x6x3 window
// of the lattice around itself into a flat bitmask, which covers every voxel that can shade any point of
// a unit face it is a corner of.
//
// One ship per slot. VsShipOccluderList gives ships that come within 2 * VSAO_REACH of each other
// different slots, so at most one candidate per slot is ever in reach of a vertex, and any ship that can
// shade a triangle is in reach of all three of its vertices. The vertices of a triangle therefore agree on
// every slot that matters. A smooth ship tag goes along with each slot as the check: where it does not
// interpolate to the provoking vertex's tag, the vertices disagreed, and the ship is out of reach of the
// whole triangle, so skipping it is exact.
//
// Four or more ships close together run out of slots, and then a vertex can have two ships of one slot in
// reach. It keeps the nearer and flags the slot. The fragments of any triangle with a flagged vertex shade
// every ship that no slot covers voxel by voxel (ship AO merging), so a crowd of small ships still shades
// like one big one. Any ship that can shade a triangle is in reach of all three of its vertices, so each
// vertex either chose it or flagged its slot, and the flag is never missed.
//
// Distance tiers (VSGameConfig.shipAoPixelDistance, shipAoMergeDistance), for crowds only: triangles with a flagged
// vertex. Near the camera all of the above runs per pixel. Farther out the vertex works out a crowd's whole AO at its
// own position, and the fragment only interpolates it, the way vanilla's smooth AO is per vertex. Past the merge
// distance the vertex counts only its three slot ships. Everything else is per pixel at any distance: the slots are
// cheap, and shade worked out at the receiver's corners is tied to them, so it changed shape and lagged behind as the
// ship moved over the ground, like a shadow dragged along. Between the first two tiers there is a transition, picked
// per program:
//   * VS_AO_LOD_DITHER, under a shader pack with temporal anti-aliasing: across a band, each pixel takes one tier or
//     the other at random, with the vertex tier's odds rising across it and the pattern changing every frame. The
//     pack's TAA averages it into a blend, and nothing is computed twice.
//   * otherwise a crossfade: VsShipAoLod keeps a grid of cells around the camera, each switching tier with
//     hysteresis and then fading over a few frames, so only cells mid-fade compute both.
// Both are read from a block VsShipOccluderList appends to the occluder list; see vsao_lodBase.

// Per-frame list of solid ship voxel CENTERS in world space; see VsShipOccluderList for the layout.
//   texel 2i:   vec4(worldX, worldY, worldZ, owning ship index)
//   texel 2i+1: vec4(qx, qy, qz, qw)   ship-to-world rotation
// Each ship's voxels are one contiguous run. After the last voxel (n = u_VsShipOccluderCount):
//   texel 2n:        vec4(world AABB min of all voxels, number of runs)
//   texel 2n+1:      vec4(world AABB max of all voxels, first texel of the LOD block)
//   texel 2n+2+2r:   vec4(run r's AABB min, first voxel)
//   texel 2n+3+2r:   vec4(run r's AABB max, end voxel + 65536 * slot)
// then the crowd grid and the LOD block.
uniform samplerBuffer u_VsShipOccluders;
uniform int u_VsShipOccluderCount;

// Three slots, one component each in the vec3/ivec3 per-slot state below. Matches VsShipOccluderList.AO_SLOTS.
const int VSAO_SLOTS = 3;
// Matches VsShipOccluderList.MAX_OCCLUDERS; bounds both the run loop and a run's voxel loop.
const int VSAO_LOOP_CAP = 1024;
// A voxel shades a point only within 1.5 of it along each of the face's axes, and weighs on its corner fill
// within 1.58 (see vsao_addVoxel), both within 1.5 in front of it: sqrt(2 * 1.58^2 + 1.5^2) in all.
const float VSAO_SHADE_REACH = 2.7;
// VSAO_SHADE_REACH, and every point of a unit face is within sqrt(2) of each of its corners, so any ship that can
// shade a triangle is within this of all three vertices. VsShipOccluderList separates same-slot ships by twice this.
const float VSAO_REACH = 4.5;
// Corner-fill candidates kept per fragment; see vsao_addVoxel. More than this are filled unconditionally.
const int VSAO_CORNERS = 8;
// How far a fragment of a triangle can be from any of its vertices: terrain and ship faces are unit quads.
const float VSAO_TRIANGLE_REACH = 1.5;

vec3 vsao_quatRotateInv(vec4 q, vec3 v) {
    vec3 qNeg = -q.xyz;
    return v + 2.0 * cross(qNeg, cross(qNeg, v) + q.w * v);
}

// Squared distance from p to the box [lo, hi].
float vsao_gapSq(vec3 p, vec3 lo, vec3 hi) {
    vec3 gap = max(max(lo - p, p - hi), vec3(0.0));
    return dot(gap, gap);
}

float vsao_q64(float x) {
    return floor(x * 64.0 + 0.5) * (1.0 / 64.0);
}

// Face-plane axes in the ship frame, as (u + v, u - v).
void vsao_faceBasis(vec3 n, out vec3 sum, out vec3 diff) {
    vec3 helper = abs(n.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 u = normalize(cross(helper, n));
    vec3 v = cross(n, u);
    sum = u + v;
    diff = u - v;
}

// The lattice axis nearest the face normal: the window's layer axis. Its rows and columns run along the
// next two axes in cyclic order.
int vsao_layerAxis(vec3 n) {
    vec3 a = abs(n);
    if (a.x >= a.y && a.x >= a.z) return 0;
    return a.y >= a.z ? 1 : 2;
}

// First of the three layers kept in window column (row, col). Every operand is a multiple of 1/64 well
// inside float range, so this is exact, and both stages get the same integer.
int vsao_layerBase(float centre, vec2 shift, int row, int col) {
    return int(floor(centre + float(row) * shift.x + float(col) * shift.y + 0.5)) - 1;
}

// ----- the AO of a point ----------------------------------------------------------------------------------

// Running sums for one point. The corner fill needs two passes over the same voxels: the first adds
// every voxel's octagon and lists the voxels that could fill a corner here, the second weighs each listed
// voxel's fill by the voxels around it.
struct VsaoSums {
    float manhattan;
    // Fill of candidates past VSAO_CORNERS, taken in full.
    float overflow;
    int corners;
    // A candidate's (x, y) offset from the point, its fill, and its normal falloff fn.
    vec4 corner[VSAO_CORNERS];
    // A candidate's weight from every voxel, itself included, so it is fn above that without others (a
    // candidate is within 1.5 on both axes, where the reach fade is 1).
    float weight[VSAO_CORNERS];
};

VsaoSums vsao_newSums() {
    VsaoSums sums;
    sums.manhattan = 0.0;
    sums.overflow = 0.0;
    sums.corners = 0;
    for (int i = 0; i < VSAO_CORNERS; i++) {
        sums.corner[i] = vec4(0.0);
        sums.weight[i] = 0.0;
    }
    return sums;
}

// pass 1 for corner candidate i: adds this voxel's weight where it has the candidate's diagonal cell as a
// diagonal cell too. See vsao_addVoxel.
void vsao_weighCorner(int i, vec2 xy, float fn, inout VsaoSums sums) {
    if (i >= sums.corners) return;
    // The candidate's diagonal cell holding this point: one block from the candidate towards
    // the point on both axes. Its fill is nonzero only where |x|, |y| > 0.5, so sign() is safe.
    vec2 cellCentre = sums.corner[i].xy - sign(sums.corner[i].xy);
    vec2 t = max(vec2(0.0), 1.0 - abs(abs(xy - cellCentre) - 1.0));
    vec2 reach = clamp((1.58 - abs(xy)) * (1.0 / 0.08), 0.0, 1.0);
    sums.weight[i] += fn * t.x * t.y * reach.x * reach.y;
}

// Adds one voxel. d is its (x+y, x-y, d_n) relative to this point: (x, y) its offset in the face plane,
// measured in the voxel's own ship frame, and d_n its distance in front of the face:
//   * edge falloff: fU = clamp(1.5 - |x|), the same for y: full across the voxel's own footprint, linear
//     to zero one block past it;
//   * the octagon: min(fU, fV, clamp(2 - (|x|+|y|))). Its diagonal cut through the corner cells is
//     vanilla's clean triangle;
//   * the corner fill fU * fV - octagon, which only lands in the voxel's four diagonal cells. Vanilla fills
//     a diagonal cell like that when another block also has it as a diagonal cell (the gap in X_X), and
//     leaves an isolated block's triangle alone.
// Weighted by 1/3 and by the normal falloff fn below.
//
// The fill used to switch on wherever a second voxel's own fill reached the point. Off the grid that
// edge runs through the middle of a cell: a 1.5 block gap showed a hard-edged strip. Instead, the fill in
// diagonal cell D is weighed by how near each other voxel is to having D as a diagonal cell too:
// h(dx) * h(dy) of its offset from D's centre, h(t) = max(0, 1 - ||t| - 1|), which is 1 at the diagonal
// spot and 0 next to D or two cells away. That weight is the same across all of D and the fill is zero on
// D's edges, so nothing can step inside a cell, and it moves continuously with the ships. On the grid it is
// exactly 1 or 0, the same as the old rule.
//
// A voxel at the diagonal spot of D can be up to 2.5 from the point along an axis, but the vertex window
// only holds every voxel within 3 of the vertex, and on a ship turned against the receiver's grid a point of
// the face can be sqrt(2) from it along a ship axis, leaving 1.59. So the weight also fades each voxel out
// from 1.5 to 1.58 along each axis. Grid neighbours that count are never past 1.5, so on the grid nothing
// changes, and the fade is still continuous.
//
// pass 0 adds the octagon and lists candidates; pass 1 adds this voxel to the candidates' weights.
void vsao_addVoxel(vec3 d, int pass, inout VsaoSums sums) {
    if (d.z <= 0.0 || d.z >= 1.5) return;
    // Fades in over the first half block as well as out over the last, so a voxel whose centre crosses the
    // face plane eases in instead of switching on at full weight. Voxels on the grid sit at 0.5 and 1.5,
    // where this is exactly 1 and 0 as before.
    float fn = smoothstep(0.0, 0.5, d.z) * (1.0 - smoothstep(0.5, 1.5, d.z));
    vec2 xy = 0.5 * vec2(d.x + d.y, d.x - d.y);
    // Past 1.5 along either face axis a voxel adds nothing in pass 0 (fU or fV is 0, so the octagon and the fill
    // are too), and past 1.58 nothing in pass 1 (the reach fade is 0). Most voxels of a crowd's ships are that far
    // out along the face from any one point.
    vec2 axy = abs(xy);
    if (max(axy.x, axy.y) >= (pass == 0 ? 1.5 : 1.58)) return;

    if (pass == 0) {
        float fU = clamp(1.5 - abs(xy.x), 0.0, 1.0);
        float fV = clamp(1.5 - abs(xy.y), 0.0, 1.0);
        float manhattanDist = max(abs(d.x), abs(d.y));
        float octagon = min(min(fU, fV), clamp(2.0 - manhattanDist, 0.0, 1.0));
        float fill = (1.0 / 3.0) * fn * max(0.0, fU * fV - octagon);
        sums.manhattan += (1.0 / 3.0) * fn * octagon;
        if (fill > 0.0) {
            if (sums.corners < VSAO_CORNERS) {
                // Constant indices only, here and wherever the arrays are read: indexed by a variable, the whole
                // struct lives in local memory, and every voxel stored and reloaded all of it. In a crowd of ships
                // that was nine tenths of the frame.
                for (int i = 0; i < VSAO_CORNERS; i++) {
                    if (i == sums.corners) sums.corner[i] = vec4(xy, fill, fn);
                }
                sums.corners++;
            } else {
                sums.overflow += fill;
            }
        }
    } else {
        // One call per candidate with a literal index: a loop here is nested in the voxel loops and the compiler
        // leaves it rolled, which puts the arrays back in local memory.
        vsao_weighCorner(0, xy, fn, sums);
        vsao_weighCorner(1, xy, fn, sums);
        vsao_weighCorner(2, xy, fn, sums);
        vsao_weighCorner(3, xy, fn, sums);
        vsao_weighCorner(4, xy, fn, sums);
        vsao_weighCorner(5, xy, fn, sums);
        vsao_weighCorner(6, xy, fn, sums);
        vsao_weighCorner(7, xy, fn, sums);
    }
}

// Ship AO merging FAST (VSGameConfig.shipAoMerging): a crowd ship's voxel, in pass 0 only. It adds its octagon and
// its whole corner fill, octagon + max(0, fU * fV - octagon), without weighing the fill by the voxels around it, and
// it adds nothing to the slot voxels' candidate weights. That skips the second walk over the crowd, which was most
// of its cost. On the grid the only difference is a lone block's corner cells, filled instead of cut at the
// diagonal: at most a third of fU * fV = 1/4 there, about 0.05 darker in the final multiplier.
void vsao_addVoxelFast(vec3 d, inout VsaoSums sums) {
    if (d.z <= 0.0 || d.z >= 1.5) return;
    float fn = smoothstep(0.0, 0.5, d.z) * (1.0 - smoothstep(0.5, 1.5, d.z));
    vec2 xy = 0.5 * vec2(d.x + d.y, d.x - d.y);
    float fU = clamp(1.5 - abs(xy.x), 0.0, 1.0);
    float fV = clamp(1.5 - abs(xy.y), 0.0, 1.0);
    float octagon = min(min(fU, fV), clamp(2.0 - max(abs(d.x), abs(d.y)), 0.0, 1.0));
    sums.manhattan += (1.0 / 3.0) * fn * max(octagon, fU * fV);
}

// Adds one slot's voxels to the running sums. Returns the slot's ship index + 1 when it shaded this
// point from its window, else 0; sets contended when the slot is flagged.
uint vsao_accumulate(vec4 manhattan, uvec4 cells, vec4 origin, vec4 normalShip, int pass, inout bool contended,
                     inout VsaoSums sums) {
    contended = contended || manhattan.w > 0.0 || (cells.w & 0x80000000u) != 0u;
    uint tag = (cells.w >> 12u) & 0x7FFFFu;
    // Empty at the provoking vertex, or the triangle's vertices chose different ships for this slot. Every
    // vertex measured .xy from its own ship's anchor, so near the provoking vertex a disagreeing vertex still
    // drags .xy by its tiny weight times the anchors' distance, which is many blocks: a loose tolerance there
    // shaded phantom voxels near vertices in crowds. A tag all three vertices agree on interpolates to itself
    // within a few ulps, so the tolerance is relative and tight, and the drag it lets through is ~1e-3 block.
    if (tag == 0u || abs(manhattan.z - float(tag)) > float(tag) * 1.0e-5) return 0u;

    vec3 n = normalShip.xyz;
    vec3 sum;
    vec3 diff;
    vsao_faceBasis(n, sum, diff);
    int aL = vsao_layerAxis(n);
    int a0 = (aL + 1) % 3;
    int a1 = (aL + 2) % 3;
    // One lattice step along each window axis, as a change in (x+y, x-y, d_n).
    vec3 stepRow = vec3(sum[a0], diff[a0], n[a0]);
    vec3 stepCol = vec3(sum[a1], diff[a1], n[a1]);
    vec3 stepLayer = vec3(sum[aL], diff[aL], n[aL]);
    // The window's corner, relative to this point.
    vec3 base = origin.xyz - vec3(manhattan.xy, 0.0);
    int shift64 = int(normalShip.w);
    vec2 shift = vec2(float((shift64 & 255) - 64), float((shift64 >> 8) - 64)) * (1.0 / 64.0);

    cells.w &= 0xFFFu;
    for (int w = 0; w < 4; w++) {
        uint word = cells[w];
        for (int bit = w * 32; word != 0u; word >>= 1u, bit++) {
            if ((word & 1u) == 0u) continue;
            int layer = bit / 36;
            int col = (bit - layer * 36) / 6;
            int row = bit - layer * 36 - col * 6;
            layer += vsao_layerBase(origin.w, shift, row, col);
            // (x+y, x-y, d_n) of this voxel relative to the point.
            vec3 d = base + float(row) * stepRow + float(col) * stepCol + float(layer) * stepLayer;
            vsao_addVoxel(d, pass, sums);
        }
    }
    return tag;
}

// Adds ships in shading reach of worldPos voxel by voxel, straight from the occluder list: with only false every
// ship but selfShip whose tag (index + 1) is not in tags, with only true just the ships whose tags are. fast: the
// one-pass FAST merging (vsao_addVoxelFast).
void vsao_accumulateRuns(vec3 worldPos, vec3 normal, int selfShip, uvec3 tags, bool only, bool fast, int pass,
                         inout VsaoSums sums) {
    // Everything was added in pass 0; see vsao_addVoxelFast.
    if (fast && pass == 1) return;
    int count = u_VsShipOccluderCount;
    int runs = min(int(texelFetch(u_VsShipOccluders, count * 2).w), VSAO_LOOP_CAP);
    // Only the runs the crowd grid lists for this point's cell (VsShipOccluderList): every run whose AABB comes
    // within reach of the cell, in ascending order, so these are the runs, in the same order, that a scan of them
    // all would get past the reach test below. Outside the grid no run is in reach.
    int grid = count * 2 + 2 + runs * 2;
    vec4 gridOrigin = texelFetch(u_VsShipOccluders, grid);
    vec4 gridSize = texelFetch(u_VsShipOccluders, grid + 1);
    ivec3 dims = ivec3(gridSize.xyz);
    ivec3 gridCell = ivec3(floor((worldPos - gridOrigin.xyz) * gridOrigin.w));
    if (any(lessThan(gridCell, ivec3(0))) || any(greaterThanEqual(gridCell, dims))) return;
    vec4 cellEntry = texelFetch(u_VsShipOccluders,
        grid + 2 + gridCell.x + dims.x * (gridCell.y + dims.y * gridCell.z));
    int list = grid + int(gridSize.w);
    int first = int(cellEntry.x);
    int listed = min(int(cellEntry.y), VSAO_LOOP_CAP);
    for (int k = first; k < first + listed; k++) {
        vec4 runLo = texelFetch(u_VsShipOccluders, list + 2 * k);
        vec4 runHi = texelFetch(u_VsShipOccluders, list + 2 * k + 1);
        if (vsao_gapSq(worldPos, runLo.xyz, runHi.xyz) >= VSAO_SHADE_REACH * VSAO_SHADE_REACH) continue;
        vec3 runCentre = 0.5 * (runLo.xyz + runHi.xyz) - worldPos;
        float slabMid = dot(runCentre, normal);
        float slabHalf = dot(0.5 * (runHi.xyz - runLo.xyz), abs(normal));
        if (slabMid + slabHalf <= 0.0 || slabMid - slabHalf >= 1.5) continue;
        int start = int(runLo.w);
        int end = min(int(runHi.w) & 0xFFFF, start + VSAO_LOOP_CAP);
        vec4 anchor = texelFetch(u_VsShipOccluders, start * 2);
        if (int(anchor.w) == selfShip || any(equal(tags, uvec3(uint(anchor.w) + 1u))) != only) continue;

        vec4 q = texelFetch(u_VsShipOccluders, start * 2 + 1);
        vec3 n = vsao_quatRotateInv(q, normal);
        vec3 sum;
        vec3 diff;
        vsao_faceBasis(n, sum, diff);
        for (int i = start; i < end; i++) {
            vec3 rel = texelFetch(u_VsShipOccluders, i * 2).xyz - worldPos;
            // What vsao_addVoxel would reject, found before the rotation (which keeps lengths and dot products):
            // outside the slab in front of the face, or farther along the face than 1.5 (pass 0) or 1.58 (pass 1)
            // on both axes can reach, i.e. that times sqrt(2) in the plane.
            float dn = dot(rel, normal);
            if (dn <= 0.0 || dn >= 1.5 || dot(rel, rel) - dn * dn >= (pass == 0 ? 2.0 * 1.5 * 1.5 : 2.0 * 1.58 * 1.58)) continue;
            vec3 offset = vsao_quatRotateInv(q, rel);
            vec3 d = vec3(dot(offset, sum), dot(offset, diff), dot(offset, n));
            if (fast) {
                vsao_addVoxelFast(d, sums);
            } else {
                vsao_addVoxel(d, pass, sums);
            }
        }
    }
}

// Adds corner candidate i's fill, weighed by the voxels around it, to the occlusion. Called with literal indices
// (a loop here stays rolled and puts the sums in local memory; see vsao_addVoxel).
float vsao_cornerFill(int i, float occlusion, VsaoSums sums) {
    if (i >= sums.corners) return occlusion;
    // Less the candidate's own weight, which is its fn.
    return occlusion + sums.corner[i].z * clamp(sums.weight[i] - sums.corner[i].w, 0.0, 1.0);
}

// Every candidate's corner fill added to the occlusion.
float vsao_cornerFills(float occlusion, VsaoSums sums) {
    occlusion = vsao_cornerFill(0, occlusion, sums);
    occlusion = vsao_cornerFill(1, occlusion, sums);
    occlusion = vsao_cornerFill(2, occlusion, sums);
    occlusion = vsao_cornerFill(3, occlusion, sums);
    occlusion = vsao_cornerFill(4, occlusion, sums);
    occlusion = vsao_cornerFill(5, occlusion, sums);
    occlusion = vsao_cornerFill(6, occlusion, sums);
    return vsao_cornerFill(7, occlusion, sums);
}

// The AO multiplier in [0.4, 1] for a summed occlusion. Vanilla's range. Smooth AO averages four samples per vertex
// -- the cell in front of the face, always open for a visible face, the two sides and the corner -- with a solid one
// counting 0.2: one occluder (a third of full occlusion here) gives 0.8, the worst case 0.4. Mapping onto [0.2, 1]
// made a ship a third darker than the same block in the world, which read as a halo around any ship standing
// against a wall.
float vsao_multiplier(float occlusion) {
    return mix(0.4, 1.0, 1.0 - clamp(occlusion, 0.0, 1.0));
}

// The AO multiplier at worldPos from the ships vsao_accumulateRuns picks, exactly, without slots.
float vsao_runsAo(vec3 worldPos, vec3 normal, int selfShip, uvec3 tags, bool only) {
    VsaoSums sums = vsao_newSums();
    vsao_accumulateRuns(worldPos, normal, selfShip, tags, only, false, 0, sums);
    float occlusion = sums.manhattan + sums.overflow;
    if (sums.corners > 0) {
        vsao_accumulateRuns(worldPos, normal, selfShip, tags, only, false, 1, sums);
        occlusion = vsao_cornerFills(occlusion, sums);
    }
    return vsao_multiplier(occlusion);
}

// ----- distance tiers -------------------------------------------------------------------------------------
// The LOD block VsShipOccluderList appends (VsShipAoLod writes it every frame), from texel L = vsao_lodBase():
//   L:     vec4(camera position, frame number)
//   L+1:   vec4(pixel distance, dither band, merge distance, merge band)
//   L+2:   vec4(crossfade grid min cell, cell size)        cells are absolute: floor(worldPos / cell size)
//   L+3:   vec4(grid cells along x, y, z, 0)
//   L+4+c: vec4(vertex-tier weight, its min and max over the cell and its 26 neighbours, 0)
//          cell c = x + X * (y + Y * z); outside the grid the weight is 1

int vsao_lodBase() {
    return int(texelFetch(u_VsShipOccluders, u_VsShipOccluderCount * 2 + 1).w);
}

// The crowd-free fallback for points outside the crossfade grid: vec4(1, 1, 1, 0).
vec4 vsao_lodCell(int base, vec3 worldPos) {
    vec4 grid = texelFetch(u_VsShipOccluders, base + 2);
    ivec3 dims = ivec3(texelFetch(u_VsShipOccluders, base + 3).xyz);
    ivec3 cell = ivec3(floor(worldPos / grid.w)) - ivec3(grid.xyz);
    if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, dims))) return vec4(1.0, 1.0, 1.0, 0.0);
    return texelFetch(u_VsShipOccluders, base + 4 + cell.x + dims.x * (cell.y + dims.y * cell.z));
}

#ifdef VS_AO_VERTEX
// ===== vertex stage =======================================================================================

#ifndef VS_AO_NO_VARYINGS
// .xy: (x+y, x-y) of this vertex in the slot ship's lattice, measured from the ship's anchor voxel.
// .z:  the slot's ship index + 1, or 0 when empty. Smooth on purpose: it only interpolates to the provoking
//      vertex's value when every vertex of the triangle chose the same ship.
// .w:  1 when another ship of this slot was in reach too and lost out to the chosen one, else 0. Smooth, so
//      every fragment of the triangle sees it.
out vec4 v_VsAoManhattan[VSAO_SLOTS];
// Occupied cells of the provoking vertex's window, bit (row + 6 * col + 36 * layer). Bits 108-126 repeat
// that vertex's ship tag and bit 127 its flag from .w above, for fragments where interpolation leaves .w 0.
flat out uvec4 v_VsAoCells[VSAO_SLOTS];
// .xyz: the window's corner as (x+y, x-y, normal distance), measured like v_VsAoManhattan.
// .w:   the lattice layer the shading slab is centred on above the corner column, in 64ths.
flat out vec4 v_VsAoOrigin[VSAO_SLOTS];
// .xyz: face normal in the slot ship's frame. .w: how that layer shifts per row and per column, in 64ths,
// packed as (row + 64) + 256 * (col + 64).
flat out vec4 v_VsAoNormal[VSAO_SLOTS];
// The whole AO multiplier at this vertex, for a crowd's fragments in the per-vertex tier; 1 where none of the
// triangle's fragments are. An includer short of varyings defines v_VsAoVertex as a spare component of one of its own.
#ifndef v_VsAoVertex
out float v_VsAoVertex;
#endif
#endif

// Fills one slot's varyings from directory run `run`, or leaves the slot empty when run < 0. contended:
// another run of this slot was in reach.
void vsao_buildSlot(int run, bool contended, int count, vec3 worldPos, vec3 worldNormal,
                    out vec4 manhattan, out uvec4 cells, out vec4 origin, out vec4 normalShip) {
    manhattan = vec4(0.0);
    cells = uvec4(0u);
    origin = vec4(0.0);
    normalShip = vec4(0.0, 1.0, 0.0, 0.0);
    if (run < 0) return;

    int start = int(texelFetch(u_VsShipOccluders, count * 2 + 2 + run * 2).w);
    int end = min(int(texelFetch(u_VsShipOccluders, count * 2 + 3 + run * 2).w) & 0xFFFF, start + VSAO_LOOP_CAP);
    vec4 anchor = texelFetch(u_VsShipOccluders, start * 2);
    vec4 q = texelFetch(u_VsShipOccluders, start * 2 + 1);
    mat3 toShip = mat3(vsao_quatRotateInv(q, vec3(1.0, 0.0, 0.0)),
                       vsao_quatRotateInv(q, vec3(0.0, 1.0, 0.0)),
                       vsao_quatRotateInv(q, vec3(0.0, 0.0, 1.0)));
    vec3 n = toShip * worldNormal;
    // This vertex in lattice coordinates: the ship's voxel centres sit on the integers.
    vec3 lat = toShip * (worldPos - anchor.xyz);
    vec3 sum;
    vec3 diff;
    vsao_faceBasis(n, sum, diff);
    manhattan = vec4(dot(lat, sum), dot(lat, diff), anchor.w + 1.0, contended ? 1.0 : 0.0);

    int aL = vsao_layerAxis(n);
    int a0 = (aL + 1) % 3;
    int a1 = (aL + 2) % 3;
    // Rows and columns: a voxel that can shade a point within sqrt(2) of this vertex lies within
    // 1.5 + sqrt(2) of it along each window axis, i.e. in [floor - 2, floor + 3], while the face is
    // parallel to a lattice plane. Steeper faces can need more, and the window edges drop it.
    ivec2 corner = ivec2(int(floor(lat[a0])) - 2, int(floor(lat[a1])) - 2);
    // Layers: the voxels shading the face fill the slab 0 < d_n < 1.5 in front of it, at most three
    // layers deep. Above column (row, col) the slab is centred on layer centre + row * shift.x +
    // col * shift.y; tilted faces just make that sheared.
    float centre = vsao_q64((dot(n, lat) + 0.75 - n[a0] * float(corner.x) - n[a1] * float(corner.y)) / n[aL]);
    vec2 shift = vec2(vsao_q64(-n[a0] / n[aL]), vsao_q64(-n[a1] / n[aL]));

    for (int i = start; i < end; i++) {
        vec3 c = texelFetch(u_VsShipOccluders, i * 2).xyz;
        ivec3 o = ivec3(floor(toShip * (c - anchor.xyz) + 0.5));
        int row = o[a0] - corner.x;
        int col = o[a1] - corner.y;
        if (row < 0 || row >= 6 || col < 0 || col >= 6) continue;
        int layer = o[aL] - vsao_layerBase(centre, shift, row, col);
        if (layer < 0 || layer >= 3) continue;
        int bit = row + col * 6 + layer * 36;
        cells[bit >> 5] |= 1u << uint(bit & 31);
    }
    cells.w |= (uint(manhattan.z) << 12u) | (contended ? 0x80000000u : 0u);

    vec3 cornerLat = vec3(0.0);
    cornerLat[a0] = float(corner.x);
    cornerLat[a1] = float(corner.y);
    origin = vec4(dot(cornerLat, sum), dot(cornerLat, diff), dot(cornerLat - lat, n), centre);
    ivec2 shift64 = ivec2(shift * 64.0) + 64;
    normalShip = vec4(n, float(shift64.x + 256 * shift64.y));
}

// The nearest run of each slot within VSAO_REACH of this vertex, or -1, and whether another run of the slot was in
// reach too. crowdNear: whether any vertex of a triangle through this one may have such a slot, i.e. two runs of one
// slot are within VSAO_REACH plus the triangle's size.
//
// Only runs with something in front of the face count. A voxel shades the face from the slab up to 1.5 in front of its
// plane, which all of a flat face shares, so a run whose AABB misses the slab shades no point of it and every vertex
// leaves it out alike. Most ships within reach of a face are behind it: the rest of the pile it belongs to.
void vsao_pickSlots(vec3 worldPos, vec3 worldNormal, int selfShip, out ivec3 slotRun, out bvec3 slotContended,
                    out bool crowdNear) {
    const float NEAR = VSAO_REACH + VSAO_TRIANGLE_REACH;
    slotRun = ivec3(-1);
    slotContended = bvec3(false);
    crowdNear = false;
    bvec3 slotNear = bvec3(false);
    vec3 slotDistSq = vec3(VSAO_REACH * VSAO_REACH);
    int count = u_VsShipOccluderCount;
    vec4 lo = texelFetch(u_VsShipOccluders, count * 2);
    vec3 hi = texelFetch(u_VsShipOccluders, count * 2 + 1).xyz;
    // Without a ship in reach here there is nothing to shade this vertex, whatever its neighbours have.
    if (vsao_gapSq(worldPos, lo.xyz, hi) >= VSAO_REACH * VSAO_REACH) return;
    int runs = min(int(lo.w), VSAO_LOOP_CAP);
    for (int r = 0; r < runs; r++) {
        vec4 runLo = texelFetch(u_VsShipOccluders, count * 2 + 2 + r * 2);
        vec4 runHi = texelFetch(u_VsShipOccluders, count * 2 + 3 + r * 2);
        int k = int(runHi.w) >> 16;
        float distSq = vsao_gapSq(worldPos, runLo.xyz, runHi.xyz);
        if (k >= VSAO_SLOTS || distSq >= NEAR * NEAR) continue;
        float slabMid = dot(0.5 * (runLo.xyz + runHi.xyz) - worldPos, worldNormal);
        float slabHalf = dot(0.5 * (runHi.xyz - runLo.xyz), abs(worldNormal));
        // The margin is for ships level with the face, which rounding would put in front of it at some vertices and not at
        // others; a voxel that close to the plane weighs nothing (fn in vsao_addVoxel).
        if (slabMid + slabHalf <= 0.002 || slabMid - slabHalf >= 1.498) continue;
        if (int(texelFetch(u_VsShipOccluders, int(runLo.w) * 2).w) == selfShip) continue;
        if (slotNear[k]) crowdNear = true;
        slotNear[k] = true;
        if (distSq >= VSAO_REACH * VSAO_REACH) continue;
        if (slotRun[k] >= 0) slotContended[k] = true;
        if (distSq >= slotDistSq[k]) continue;
        slotDistSq[k] = distSq;
        slotRun[k] = r;
    }
}

// Ship tag (index + 1) of directory run `run`, or 0 for none.
uint vsao_runTag(int run) {
    if (run < 0) return 0u;
    int count = u_VsShipOccluderCount;
    int start = int(texelFetch(u_VsShipOccluders, count * 2 + 2 + run * 2).w);
    return uint(texelFetch(u_VsShipOccluders, start * 2).w) + 1u;
}

// The whole AO multiplier at this vertex, per the merge tier: every ship in reach (merging) inside the merge
// distance, only the three slot ships past it plus its band, a blend between. VS_NO_AO_MERGE: only the slot ships.
float vsao_vertexAo(vec3 worldPos, vec3 worldNormal, int selfShip, ivec3 slotRun) {
    uvec3 slotTags = uvec3(vsao_runTag(slotRun.x), vsao_runTag(slotRun.y), vsao_runTag(slotRun.z));
#ifdef VS_NO_AO_MERGE
    return vsao_runsAo(worldPos, worldNormal, selfShip, slotTags, true);
#else
    int base = vsao_lodBase();
    vec4 camera = texelFetch(u_VsShipOccluders, base);
    vec4 distances = texelFetch(u_VsShipOccluders, base + 1);
    float merged = 1.0 - smoothstep(distances.z, distances.z + distances.w, distance(worldPos, camera.xyz));
    float ao = merged > 0.0 ? vsao_runsAo(worldPos, worldNormal, selfShip, uvec3(0u), false) : 1.0;
    if (merged >= 1.0) return ao;
    return mix(vsao_runsAo(worldPos, worldNormal, selfShip, slotTags, true), ao, merged);
#endif
}

#ifndef VS_AO_NO_VARYINGS
// Which tiers some fragment of a triangle through this vertex may use: .x per pixel, .y per vertex. Every such
// fragment is within VSAO_TRIANGLE_REACH of all three vertices, so each vertex alone gives the same answer for
// every tier one of them is needed in; the crossfade grid's cells are bigger than that, so the 26 neighbours'
// min and max cover it.
bvec2 vsao_lodNeeds(vec3 worldPos) {
    int base = vsao_lodBase();
#ifdef VS_AO_LOD_DITHER
    vec4 camera = texelFetch(u_VsShipOccluders, base);
    vec4 distances = texelFetch(u_VsShipOccluders, base + 1);
    float d = distance(worldPos, camera.xyz);
    return bvec2(d < distances.x + distances.y + VSAO_TRIANGLE_REACH, d > distances.x - VSAO_TRIANGLE_REACH);
#else
    vec4 cell = vsao_lodCell(base, worldPos);
    return bvec2(cell.y < 1.0, cell.z > 0.0);
#endif
}

// Writes every ship-AO varying for this vertex. worldPos is absolute; selfShip is the occluder index of
// the ship being drawn, whose own AO the mesher already baked, or -1.
void vsao_emit(bool shaded, vec3 worldPos, vec3 worldNormal, int selfShip) {
    ivec3 slotRun = ivec3(-1);
    bvec3 slotContended = bvec3(false);
    bvec2 needs = bvec2(true, false);
    bool crowdNear = false;
    int count = u_VsShipOccluderCount;
    if (shaded && count > 0) {
        vsao_pickSlots(worldPos, worldNormal, selfShip, slotRun, slotContended, crowdNear);
        // Where one vertex of a triangle is flagged, crowdNear holds at all three, so each has its AO worked out.
        if (crowdNear) needs = vsao_lodNeeds(worldPos);
    }
    v_VsAoVertex = needs.y && any(greaterThanEqual(slotRun, ivec3(0)))
        ? vsao_vertexAo(worldPos, worldNormal, selfShip, slotRun) : 1.0;
    // A flagged vertex makes a crowd of every triangle it is in, and past the per-pixel tier those read no slots, only the
    // flag.
    bool flagOnly = !needs.x && any(slotContended);
    if (flagOnly) slotRun = ivec3(-1);
    vsao_buildSlot(slotRun.x, slotContended.x, count, worldPos, worldNormal,
                   v_VsAoManhattan[0], v_VsAoCells[0], v_VsAoOrigin[0], v_VsAoNormal[0]);
    vsao_buildSlot(slotRun.y, slotContended.y, count, worldPos, worldNormal,
                   v_VsAoManhattan[1], v_VsAoCells[1], v_VsAoOrigin[1], v_VsAoNormal[1]);
    vsao_buildSlot(slotRun.z, slotContended.z, count, worldPos, worldNormal,
                   v_VsAoManhattan[2], v_VsAoCells[2], v_VsAoOrigin[2], v_VsAoNormal[2]);
    if (flagOnly) {
        v_VsAoManhattan[0].w = 1.0;
        v_VsAoCells[0].w |= 0x80000000u;
    }
}
#endif

#else
// ===== fragment stage =====================================================================================

#ifdef VS_AO_MERGE_FAST
const bool VSAO_FAST = true;
#else
const bool VSAO_FAST = false;
#endif

in vec4 v_VsAoManhattan[VSAO_SLOTS];
flat in uvec4 v_VsAoCells[VSAO_SLOTS];
flat in vec4 v_VsAoOrigin[VSAO_SLOTS];
flat in vec4 v_VsAoNormal[VSAO_SLOTS];
#ifndef v_VsAoVertex
in float v_VsAoVertex;
#endif

// Every voxel that shades this fragment, slot by slot and then the crowd fallback, in the given pass.
void vsao_pass(vec3 worldPos, vec3 normal, int selfShip, int pass, inout VsaoSums sums) {
    bool contended = false;
    uvec3 covered;
    covered.x = vsao_accumulate(v_VsAoManhattan[0], v_VsAoCells[0], v_VsAoOrigin[0], v_VsAoNormal[0],
                                pass, contended, sums);
    covered.y = vsao_accumulate(v_VsAoManhattan[1], v_VsAoCells[1], v_VsAoOrigin[1], v_VsAoNormal[1],
                                pass, contended, sums);
    covered.z = vsao_accumulate(v_VsAoManhattan[2], v_VsAoCells[2], v_VsAoOrigin[2], v_VsAoNormal[2],
                                pass, contended, sums);
#ifndef VS_NO_AO_MERGE
    // Ship AO merging (VSGameConfig.shipAoMerging, unless OFF): the ships of a crowd no slot covered, voxel by voxel.
    if (contended) {
        vsao_accumulateRuns(worldPos, normal, selfShip, covered, false, VSAO_FAST, pass, sums);
    }
#endif
}

// The per-pixel tier's AO multiplier for this fragment.
float vsao_pixelAo(vec3 worldPos, vec3 normal, int selfShip) {
    VsaoSums sums = vsao_newSums();
    vsao_pass(worldPos, normal, selfShip, 0, sums);
    float occlusion = sums.manhattan + sums.overflow;
    if (sums.corners > 0) {
        vsao_pass(worldPos, normal, selfShip, 1, sums);
        occlusion = vsao_cornerFills(occlusion, sums);
    }
    return vsao_multiplier(occlusion);
}

// How much of this fragment's AO comes from the per-vertex tier: 0 or 1 under VS_AO_LOD_DITHER, the cell's fade
// otherwise.
float vsao_lodWeight(vec3 worldPos) {
    int base = vsao_lodBase();
#ifdef VS_AO_LOD_DITHER
    vec4 camera = texelFetch(u_VsShipOccluders, base);
    vec4 distances = texelFetch(u_VsShipOccluders, base + 1);
    float odds = clamp((distance(worldPos, camera.xyz) - distances.x) / distances.y, 0.0, 1.0);
    // Interleaved gradient noise, shifted every frame so the pack's TAA averages it out.
    vec2 p = gl_FragCoord.xy + 5.588238 * float(int(camera.w) & 63);
    float noise = fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
    return noise < odds ? 1.0 : 0.0;
#else
    return vsao_lodCell(base, worldPos).x;
#endif
}

// Ship AO multiplier in [0.4, 1] for this fragment. worldPos is absolute; selfShip as the vertex stage's.
float vsao_shipAo(vec3 worldPos, vec3 normal, int selfShip) {
    // No ship in reach at any vertex: most of what is on screen.
    if ((v_VsAoCells[0].w | v_VsAoCells[1].w | v_VsAoCells[2].w) < 4096u && v_VsAoVertex >= 0.9999
        && v_VsAoManhattan[0].w + v_VsAoManhattan[1].w + v_VsAoManhattan[2].w <= 0.0) return 1.0;
    // Only crowds have tiers: a flag at any of the three vertices (its own bit where interpolation leaves none).
    bool crowd = v_VsAoManhattan[0].w + v_VsAoManhattan[1].w + v_VsAoManhattan[2].w > 0.0
        || ((v_VsAoCells[0].w | v_VsAoCells[1].w | v_VsAoCells[2].w) & 0x80000000u) != 0u;
    float lod = crowd ? vsao_lodWeight(worldPos) : 0.0;
    if (lod >= 1.0) return v_VsAoVertex;
    float pixel = vsao_pixelAo(worldPos, normal, selfShip);
    return lod <= 0.0 ? pixel : mix(pixel, v_VsAoVertex, lod);
}
#endif
// ===== end ship AO =======================================================================================
