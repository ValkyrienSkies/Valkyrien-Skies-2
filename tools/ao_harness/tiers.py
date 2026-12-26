"""The distance tiers of ship AO, everything past the per-pixel distance: python3 tiers.py [scenes]

Few ships (no slot shared) must match the exact per-pixel value at any distance. In a crowd every pixel must be either
exact or the per-vertex tier's value, which comes from the same shader with every triangle taken for a crowd."""
import os, sys
import numpy as np
import aoh
from aoh import *

SRC = os.path.join(REPO, SHIP_AO)
real = open(SRC).read()
FORCE = {"if (crowdNear) needs": "needs", "bool flagOnly = !needs.x && any(slotContended);": "bool flagOnly = !needs.x;",
         "float lod = crowd ? vsao_lodWeight(worldPos) : 0.0;": "float lod = vsao_lodWeight(worldPos);"}
forced = real
for a, b in FORCE.items():
    assert forced.count(a) == 1, a
    forced = forced.replace(a, b)
forced_path = os.path.join(HERE, "forced_tier.glsl")
open(forced_path, "w").write(forced)
build_shaders("0.5")
aoh.VSH["forced"] = aoh.FSH["forced"] = forced_path
build_shaders("forced")

rng = np.random.default_rng(11)
b = np.array([0, -60, 0.0])
bad = 0
worst = {"few": 0.0, "crowd": 0.0}
old = 0.0
shares = []
for t in range(int(sys.argv[1]) if len(sys.argv) > 1 else 30):
    crowd = t % 2 == 1
    ships = []
    for i in range(rng.integers(5, 11) if crowd else rng.integers(1, 4)):
        off = np.array([rng.uniform(-3, 4), rng.uniform(0, 0.4), rng.uniform(-3, 4)])
        cells = [(x, 0, z) for x in range(rng.integers(1, 3)) for z in range(rng.integers(1, 3))]
        ships.append(Ship(i, cells, b + off, qaxis((0, 1, 0), rng.uniform(-0.6, 0.6))))
    eye = b + (0.5, 6, 3.5)
    os.environ["AO_LOD"] = f"{eye[0]} {eye[1]} {eye[2]} 0 48"
    ground = list(ground_faces(-8, 11, -8, 11, -60))
    img, slots = render(ships, ground, eye, b + (0.5, 0, 0.5), W=480, H=270)
    tier, _ = render(ships, ground, eye, b + (0.5, 0, 0.5), gen="forced", W=480, H=270)
    m = img[..., 3] > 0
    exact = np.abs(img[..., 0] - img[..., 1])[m]
    vertex = np.abs(img[..., 0] - tier[..., 0])[m]
    d = np.minimum(exact, vertex) if crowd else exact
    kind = "crowd" if crowd else "few"
    worst[kind] = max(worst[kind], float(d.max()))
    if not crowd: old = max(old, float(np.abs(tier[..., 0] - img[..., 1])[m].max()))
    else: shares.append(float((exact > 0.004).mean()))
    if d.max() > 0.004:
        bad += 1
        print(f"scene {t} ({kind}, {len(ships)} ships): off by {d.max():.3f} on {(d > 0.004).sum()} px")
print(f"few ships: worst {worst['few']:.4f} from exact (per vertex it would be {old:.3f})")
print(f"crowds: worst {worst['crowd']:.4f} from both tiers; {100 * np.mean(shares):.1f}% of pixels per vertex")
print("PASS" if not bad else f"FAIL: {bad} scenes")
sys.exit(bool(bad))
