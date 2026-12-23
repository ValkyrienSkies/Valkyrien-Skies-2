import numpy as np
from aoh import *
build_shaders("0.5")
rng = np.random.default_rng(7)
b = np.array([0, -60, 0.0])
worst = 0
for t in range(int(__import__("sys").argv[1]) if len(__import__("sys").argv) > 1 else 40):
    n = rng.integers(2, 7)
    ships = []
    for i in range(n):
        off = np.array([rng.uniform(-2.5, 3.5), rng.choice([0.0, rng.uniform(0, 0.4)]), rng.uniform(-2.5, 3.5)])
        q = (0, 0, 0, 1) if rng.random() < 0.6 else qaxis((0, 1, 0), rng.uniform(-0.6, 0.6))
        cells = [(0, 0, 0)] if rng.random() < 0.6 else [(x, 0, z) for x in range(2) for z in range(rng.integers(1, 3))]
        ships.append(Ship(i, cells, b + off, q))
    img, slots = render(ships, ground_faces(-6, 9, -6, 9, -60), b + (0.5, 6, 3.5), b + (0.5, 0, 0.5), W=480, H=270)
    m = img[..., 3] > 0
    d = np.abs(img[..., 0] - img[..., 1])[m].max(); worst = max(worst, d)
    if d > 0.004: report(f"fuzz {t} n={n}", img, slots)
print("fuzz worst vsao-vs-exact:", round(float(worst), 4))
for g in (1.25, 1.5, 1.75):
    for dz in (0.0, 0.375):
        ships = [Ship(0, [(0, 0, 0)], b), Ship(1, [(0, 0, 0)], b + (1 + g, 0.25 * (dz > 0), dz))]
        img, slots = render(ships, ground_faces(-4, 7, -4, 5, -60), b + (1.75, 3.5, 0.91), b + (1.75, 0, 0.9), W=900, H=600)
        report(f"gap {g} dz {dz}", img, slots)
