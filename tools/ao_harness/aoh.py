"""Static ship-AO harness: the real VsShipOccluderList (Java) builds the buffer, the real vsao shader blocks
(cut from the repo's shader files) run through the real GL rasterizer. Per pixel it writes
  R = vsao pipeline (what the game draws now)
  G = exact per-fragment loop, current formula (what R must equal)
  B = HEAD 8035ecbd's per-fragment vs_sosShipAo
"""
import os, re, struct, subprocess, sys
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = "/media/Other/Software/programming/java/Valkyrien-Skies-2"
# Ship AO lives in one include, both stages; the generation no longer matters to it.
SHIP_AO = "common/src/main/resources/assets/valkyrienskies/shaders/include/vs_ship_ao.glsl"
VSH = {"0.5": SHIP_AO, "0.9": SHIP_AO}
FSH = {"0.5": SHIP_AO, "0.9": SHIP_AO}
HEAD_FSH = "common/src/main/resources/assets/valkyrienskies/shaders/blocks/block_layer_opaque.fsh"
HEAD_REV = "c41e59bc"

def ao_vertex(path):
    """The include's vertex stage, as the chunk vertex shaders import it."""
    return "uniform int u_VsSelfShipIndex;\n#define VS_AO_VERTEX\n" + open(path).read()

def ao_fragment(path):
    return open(path).read()

def cut(text, start, end):
    i = text.index(start); j = text.index(end, i)
    return text[i:j + len(end)]

def build_shaders(gen):
    head = subprocess.check_output(["git", "-C", REPO, "show", HEAD_REV + ":" + HEAD_FSH], text=True)
    vblock = ao_vertex(os.path.join(REPO, VSH[gen]))
    fblock = ao_fragment(os.path.join(REPO, FSH[gen]))
    hq = cut(head, "vec3 vs_sosQuatRotateInv(vec4 q, vec3 v) {", "\n}")
    hf = cut(head, "float vs_sosShipAo(vec3 worldPosWorld, vec3 nf) {", "\n}")
    vs = f"""#version 330 core
in vec3 a_Pos;
in vec3 a_Normal;
uniform mat4 u_ViewProj;
uniform ivec3 u_VsRenderOrigin;
out vec3 v_CameraRelWorldPos;
flat out vec3 v_WorldNormal;
{vblock}
void main() {{
    v_CameraRelWorldPos = a_Pos;
    v_WorldNormal = normalize(a_Normal);
    gl_Position = u_ViewProj * vec4(a_Pos, 1.0);
    vsao_emit(true, v_CameraRelWorldPos + vec3(u_VsRenderOrigin), v_WorldNormal, u_VsSelfShipIndex);
}}
"""
    fs = f"""#version 330 core
in vec3 v_CameraRelWorldPos;
flat in vec3 v_WorldNormal;
uniform ivec3 u_VsRenderOrigin;
uniform int u_VsSelfShipIndex;
out vec4 o_Out;
#define VS_SOS_OCCLUDER_LOOP_CAP 1024
{fblock}
{hq}
{hf}
float exactNow(vec3 p, vec3 n, int selfShip) {{
    VsaoSums sums = vsao_newSums();
    vsao_accumulateRuns(p, n, selfShip, uvec3(0u), false, false, 0, sums);
    float occlusion = sums.manhattan + sums.overflow;
    if (sums.corners > 0) {{
        vsao_accumulateRuns(p, n, selfShip, uvec3(0u), false, false, 1, sums);
        for (int i = 0; i < sums.corners; i++)
            occlusion += sums.corner[i].z * clamp(sums.weight[i] - sums.corner[i].w, 0.0, 1.0);
    }}
    return vsao_multiplier(occlusion);
}}
void main() {{
    vec3 p = v_CameraRelWorldPos + vec3(u_VsRenderOrigin);
    o_Out = vec4(vsao_shipAo(p, v_WorldNormal, u_VsSelfShipIndex), exactNow(p, v_WorldNormal, u_VsSelfShipIndex),
                 vs_sosShipAo(p, v_WorldNormal), 1.0);
}}
"""
    open(os.path.join(HERE, f"vs_{gen}.glsl"), "w").write(vs)
    open(os.path.join(HERE, f"fs_{gen}.glsl"), "w").write(fs)

# ---- geometry -------------------------------------------------------------------------------------------
FACES = [((1, 0, 0), [(1, 0, 0), (1, 1, 0), (1, 1, 1), (1, 0, 1)]),
         ((-1, 0, 0), [(0, 0, 1), (0, 1, 1), (0, 1, 0), (0, 0, 0)]),
         ((0, 1, 0), [(0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0)]),
         ((0, -1, 0), [(0, 0, 1), (0, 0, 0), (1, 0, 0), (1, 0, 1)]),
         ((0, 0, 1), [(1, 0, 1), (1, 1, 1), (0, 1, 1), (0, 0, 1)]),
         ((0, 0, -1), [(0, 0, 0), (0, 1, 0), (1, 1, 0), (1, 0, 0)])]

def qrot(q, v):
    x, y, z, w = q; u = np.array([x, y, z]); v = np.asarray(v, float)
    return v + 2.0 * np.cross(u, np.cross(u, v) + w * v)

def qaxis(axis, ang):
    a = np.asarray(axis, float); a /= np.linalg.norm(a); s = np.sin(ang / 2)
    return (a[0] * s, a[1] * s, a[2] * s, np.cos(ang / 2))

def qmul(a, b):
    ax, ay, az, aw = a; bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz)

class Ship:
    def __init__(self, idx, cells, origin, q=(0, 0, 0, 1)):
        self.idx, self.cells, self.origin, self.q = idx, [tuple(c) for c in cells], np.asarray(origin, float), q
    def faces(self):
        s = set(self.cells)
        for c in self.cells:
            for n, quad in FACES:
                if (c[0] + n[0], c[1] + n[1], c[2] + n[2]) in s: continue
                yield [self.origin + qrot(self.q, np.add(c, v)) for v in quad], qrot(self.q, n)

def ground_faces(x0, x1, z0, z1, y):
    for x in range(x0, x1):
        for z in range(z0, z1):
            yield [np.array([x + v[0], y, z + v[2]], float) for v in FACES[2][1]], np.array([0, 1.0, 0])

def look_at(eye, target, fov=60, aspect=16 / 9, near=0.05, far=200):
    f = target - eye; f /= np.linalg.norm(f)
    up = np.array([0, 1.0, 0]) if abs(f[1]) < 0.99 else np.array([0, 0, 1.0])
    s = np.cross(f, up); s /= np.linalg.norm(s); u = np.cross(s, f)
    V = np.eye(4); V[0, :3], V[1, :3], V[2, :3] = s, u, -f; V[:3, 3] = -V[:3, :3] @ eye
    t = 1 / np.tan(np.radians(fov) / 2)
    P = np.zeros((4, 4)); P[0, 0] = t / aspect; P[1, 1] = t; P[2, 2] = (far + near) / (near - far)
    P[2, 3] = 2 * far * near / (near - far); P[3, 2] = -1
    return P @ V

LAST_COUNT = ["0"]

def render(ships, ground, eye, target, gen="0.5", W=640, H=360, tag="scene"):
    scene = "".join(f"ship {s.idx} " + " ".join(repr(float(v)) for v in (*s.q, *s.origin)) + "\n"
                    + "".join(f"c {c[0]} {c[1]} {c[2]}\n" for c in s.cells) for s in ships)
    occ = os.path.join(HERE, "occ.bin")
    jenv = open(os.path.join(HERE, "java/cp.env")).read().split("=", 1)[1].strip().strip('"')
    out = subprocess.run(["/usr/lib/jvm/java-17-openjdk/bin/java", "-cp", os.path.join(HERE, "java/cls") + ":" + jenv,
                          "OccDump", occ], input=scene, capture_output=True, text=True)
    if out.returncode: sys.exit(out.stderr)
    out = out.stdout.split()
    count, runs, slots = int(out[0]), int(out[1]), out[2] if len(out) > 2 else ""
    LAST_COUNT[0] = str(count)
    eye = np.asarray(eye, float); ro = np.floor(eye).astype(int)
    vp = look_at(eye - ro, np.asarray(target, float) - ro)
    groups = [(-1, list(ground))] + [(s.idx, list(s.faces())) for s in ships]
    buf = bytearray(struct.pack("<16f", *vp.T.flatten()) + struct.pack("<3ii", *ro, len(groups)))
    for self_idx, faces in groups:
        verts = []
        for quad, n in faces:
            for i in (0, 1, 2, 2, 3, 0):  # sodium's quad split; provoking = last vertex of each triangle
                verts += list(quad[i] - ro) + list(n)
        buf += struct.pack("<ii", self_idx, len(verts) // 6) + struct.pack(f"<{len(verts)}f", *verts)
    mesh = os.path.join(HERE, "mesh.bin"); open(mesh, "wb").write(buf)
    res = os.path.join(HERE, "out.f32")
    r = subprocess.run([os.path.join(HERE, "aor"), os.path.join(HERE, f"vs_{gen}.glsl"), os.path.join(HERE, f"fs_{gen}.glsl"),
                        occ, str(count), mesh, str(W), str(H), res], capture_output=True, text=True)
    if r.returncode: sys.exit(r.stdout + r.stderr)
    img = np.fromfile(res, np.float32).reshape(H, W, 4)[::-1]
    return img, slots

def report(tag, img, slots, save=True):
    m = img[..., 3] > 0
    R, G, B = img[..., 0][m], img[..., 1][m], img[..., 2][m]
    dRG, dRB = np.abs(R - G), np.abs(R - B)
    print(f"{tag:44s} slots[{slots}]  vsao-vs-exact max {dRG.max():.3f} (>0.02: {int((dRG > .02).sum())})"
          f"  vsao-vs-HEAD max {dRB.max():.3f} (>0.02: {int((dRB > .02).sum())})  shaded px {int((G < .999).sum())}")
    if save:
        H, W = img.shape[:2]
        def gray(ch):
            g = np.where(img[..., 3] > 0, img[..., ch], 0.35); return np.clip(g * 255, 0, 255).astype(np.uint8)
        diff = np.where(img[..., 3] > 0, np.abs(img[..., 0] - img[..., 2]), 0)
        heat = np.stack([np.clip(diff * 1275, 0, 255), np.zeros_like(diff), np.zeros_like(diff)], -1).astype(np.uint8)
        row = np.concatenate([np.stack([gray(0)] * 3, -1), np.stack([gray(2)] * 3, -1), heat], 1)
        os.makedirs(os.path.join(HERE, "png"), exist_ok=True)
        Image.fromarray(row).save(os.path.join(HERE, "png", re.sub(r"\W+", "_", tag) + ".png"))
    return dRG.max(), dRB.max()

if __name__ == "__main__":
    for g in ("0.5", "0.9"): build_shaders(g)
    print("shaders built")
