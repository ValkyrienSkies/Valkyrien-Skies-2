import numpy as np, itertools, sys
def tent(x, y):
    fU = np.clip(1.5 - abs(x), 0, 1); fV = np.clip(1.5 - abs(y), 0, 1)
    oc = min(fU, fV, np.clip(2 - abs(x) - abs(y), 0, 1)); return oc / 3, max(0, fU * fV - oc) / 3
h = lambda t: max(0.0, 1 - abs(abs(t) - 1))
def ao(px, pz, vox, rule, r=0.25):
    M = 0; cs = []; allv = []
    for vx, vz in vox:
        x, y = vx - px, vz - pz; m, c = tent(x, y); M += m
        if c > 0: cs.append((x, y, c))
        allv.append((x, y))
    if rule == "head":
        F = sum(c for *_, c in cs) if len(cs) >= 2 else 0
    else:
        s = (lambda t: 1.0) if rule == "full" else (lambda t: float(np.clip((1.5 + r - abs(t)) / r, 0, 1)))
        F = 0
        for (xa, ya, ca) in cs:
            dx0, dy0 = xa - np.sign(xa), ya - np.sign(ya)
            sa = s(xa) * s(ya)
            g = sum(h(xb - dx0) * h(yb - dy0) * s(xb) * s(yb) for (xb, yb) in allv) - sa
            F += ca * min(1, max(0, g))
    return 0.2 + 0.8 * (1 - min(1, M + F))
cells = [(x, z) for x in range(-2, 3) for z in range(-2, 3) if (x, z) != (0, 0)]
pts = [(px, pz) for px in np.linspace(0.01, 0.99, 11) for pz in np.linspace(0.01, 0.99, 11)]
rng = np.random.default_rng(1)
subs = [s for k in (1, 2, 3) for s in itertools.combinations(cells, k)] + \
       [tuple(c for c in cells if rng.random() < p) for p in (0.2, 0.35, 0.5) for _ in range(120)]
rand = [[tuple(rng.uniform(-1.5, 3.5, 2)) for _ in range(rng.integers(2, 5))] for _ in range(100)]
for rule, r in (("fade", 0.09),):
    dev = max(abs(ao(*p, [(x + .5, z + .5) for x, z in s], rule, r) - ao(*p, [(x + .5, z + .5) for x, z in s], "head"))
              for s in subs for p in pts)
    ws = 0
    for vox in rand + [[(0.5, 0.5), (1.5 + g, 0.5)] for g in (1.25, 1.5, 1.75)]:
        for z in np.linspace(-1.5, 2.5, 9):
            pr = [ao(x, z, vox, rule, r) for x in np.arange(-2, 4, 1 / 64)]
            ws = max(ws, np.abs(np.diff(pr)).max())
    print(f"{rule} r={r}: lattice max |rule-HEAD| {dev:.4f}   worst 1/64 step {ws:.4f}", flush=True)
