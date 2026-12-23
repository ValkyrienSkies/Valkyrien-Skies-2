"""Times the shipped ship-AO shader alone (no reference loops) on a jenga tower at 1920x1080.
usage: python3 bench.py VSH FSH [reps] [tag]  -- ship AO include(s) for each stage (default: the repo's).
AO_LOD="camX camY camZ pixelDistance mergeDistance" turns the distance tiers on (LOD=1 uses the view's eye)."""
import os, sys
import numpy as np
import aoh
from aoh import *

def build_bench(vsh_path, fsh_path):
    vblock = ao_vertex(vsh_path); fblock = ao_fragment(fsh_path)
    vs = open(os.path.join(HERE, "vs_0.5.glsl")).read()
    i = vs.index("uniform int u_VsSelfShipIndex;"); j = vs.index("// ===== end ship AO") + len("// ===== end ship AO")
    j = vs.index("\n", j)
    open(os.path.join(HERE, "vs_bench.glsl"), "w").write(vs[:i] + vblock + vs[j:])
    open(os.path.join(HERE, "fs_bench.glsl"), "w").write(f"""#version 330 core
in vec3 v_CameraRelWorldPos;
flat in vec3 v_WorldNormal;
uniform ivec3 u_VsRenderOrigin;
uniform int u_VsSelfShipIndex;
out vec4 o_Out;
{fblock}
void main() {{
    vec3 p = v_CameraRelWorldPos + vec3(u_VsRenderOrigin);
    float ao = vsao_shipAo(p, v_WorldNormal, u_VsSelfShipIndex);
    o_Out = vec4(ao, ao, ao, 1.0);
}}
""")

def pile(n=60, seed=5):
    """A collapsed jenga: n three-block ships heaped on the ground at random tilts."""
    rng = np.random.default_rng(seed); b = np.array([0.0, -60, 0.0]); ships = []
    for i in range(n):
        q = qmul(qaxis((0, 1, 0), rng.uniform(0, 6.28)), qaxis((1, 0, 0.3), rng.uniform(-0.9, 0.9)))
        r = rng.uniform(0, 4.5) * np.sqrt(rng.random()); a = rng.uniform(0, 6.28)
        h = max(0.0, 3.0 - r) * rng.random() * 1.2
        ships.append(Ship(i, [(0, 0, 0), (1, 0, 0), (2, 0, 0)], b + (r * np.cos(a) - 1.5, h, r * np.sin(a) - 0.5), q))
    return ships

def jenga(layers=20):
    b = np.array([0.0, -60, 0.0]); ships = []
    for y in range(layers):
        for k in range(3):
            cells = [(k, 0, z) for z in range(3)] if y % 2 == 0 else [(x, 0, k) for x in range(3)]
            ships.append(Ship(len(ships), cells, b + (0, y, 0)))
    return ships

if __name__ == "__main__":
    import subprocess
    build_shaders("0.5")
    vsh = sys.argv[1] if len(sys.argv) > 1 else os.path.join(REPO, VSH["0.5"])
    fsh = sys.argv[2] if len(sys.argv) > 2 else os.path.join(REPO, FSH["0.5"])
    reps = sys.argv[3] if len(sys.argv) > 3 else "200"
    tag = sys.argv[4] if len(sys.argv) > 4 else "run"
    build_bench(vsh, fsh)
    ships = pile() if os.environ.get("SCENE") == "pile" else jenga()
    b = np.array([0.0, -60, 0.0])
    views = {"pile": (b + (-2, 2.2, -6.5), b + (0, 0.6, 0)), "pile20": (b + (-6, 7, -19), b + (0, 0.6, 0)),
             "pile40": (b + (-12, 13, -37), b + (0, 0.6, 0))} if os.environ.get("SCENE") == "pile" else {"close": (b + (1.5, 10, -1.2), b + (1.5, 10, 1.5)), "up": (b + (1.5, 4, -0.8), b + (1.5, 30, -0.7)),
             "side": (b + (1.5, 8, -6), b + (1.5, 8, 1.5))}
    for name, (eye, target) in views.items():
        if os.environ.get("LOD"):
            os.environ["AO_LOD"] = f"{eye[0]} {eye[1]} {eye[2]} {os.environ.get('PD', '16')} {os.environ.get('MD', '48')}"
        render(ships, ground_faces(-8, 11, -8, 11, -60), eye, target, W=1920, H=1080)  # writes occ.bin, mesh.bin
        count = open(os.path.join(HERE, "occ.count")).read().strip() if os.path.exists(os.path.join(HERE, "occ.count")) else None
        res = os.path.join(HERE, f"bench_{tag}_{name}.f32")
        r = subprocess.run([os.path.join(HERE, "aor"), os.path.join(HERE, "vs_bench.glsl"), os.path.join(HERE, "fs_bench.glsl"),
                            os.path.join(HERE, "occ.bin"), LAST_COUNT[0], os.path.join(HERE, "mesh.bin"), "1920", "1080", res],
                           capture_output=True, text=True, env=dict(os.environ, AOR_BENCH=reps))
        if r.returncode: sys.exit(r.stdout + r.stderr)
        print(f"{tag:12s} {name:6s} {r.stdout.strip()}")
