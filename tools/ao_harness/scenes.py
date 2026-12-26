import sys, numpy as np
from aoh import *
for g in ("0.5", "0.9"): build_shaders(g)

def plate(n): r = n // 2; return [(x, 0, z) for x in range(-r, r + 1) for z in range(-r, r + 1)]
ONE = [(0, 0, 0)]

def pair_scenes(base, dy=0.0, q=(0, 0, 0, 1)):
    b = np.asarray(base, float)
    yield "touching", [Ship(0, ONE, b + (0, dy, 0), q), Ship(1, ONE, b + (1, dy, 0), q)], (1.0, 6, 0.5), (1.0, 0, 0.5)
    yield "gap1", [Ship(0, ONE, b + (0, dy, 0), q), Ship(1, ONE, b + (2, dy, 0), q)], (1.5, 6, 0.5), (1.5, 0, 0.5)
    yield "block on 5x5", [Ship(0, plate(5), b + (0, dy, 0), q), Ship(1, ONE, b + (0, 1 + dy, 0), q)], (0.5, 7, 3.5), (0.5, 1, 0.5)
    yield "3x3 + block at edge", [Ship(0, plate(3), b + (0, dy, 0), q), Ship(1, ONE, b + (2, dy, 0), q)], (1.5, 6, 3.5), (1.5, 0, 0.5)
    yield "two 3x3 touching", [Ship(0, plate(3), b + (0, dy, 0), q), Ship(1, plate(3), b + (3, dy, 0), q)], (1.5, 7, 4.5), (1.5, 0, 0.5)
    yield "wall + wall L", [Ship(0, [(x, y, 0) for x in range(3) for y in range(3)], b, q),
                            Ship(1, [(0, y, z) for z in range(1, 4) for y in range(3)], b, q)], (3.5, 5, 4.5), (0.5, 1, 0.5)

gens = sys.argv[1:] or ["0.5"]
for gen in gens:
    for base_name, base in (("origin", (0, -60, 0)), ("far", (12345, -60, -9876))):
        for var, dy, q in (("grid", 0, (0, 0, 0, 1)), ("settled dy-0.003", -0.003, (0, 0, 0, 1)),
                           ("tilt 0.4deg", 0, qaxis((1, 0, 0.3), np.radians(0.4)))):
            for name, ships, eye_off, tgt_off in pair_scenes(base, dy, q):
                b = np.asarray(base, float)
                img, slots = render(ships, ground_faces(int(b[0]) - 6, int(b[0]) + 8, int(b[2]) - 6, int(b[2]) + 8, b[1]),
                                    b + eye_off, b + tgt_off, gen=gen)
                report(f"{gen} {base_name} {var} {name}", img, slots, save=(base_name == "origin"))
