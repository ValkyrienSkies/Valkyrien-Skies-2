#!/usr/bin/env python3
"""Check an autotest/assembly_handover.txt run: handover_check.py <results dir> [sheet.png]

h_first, h_again: how much red every frame has. While blocks become a ship it may not drop (nothing drawn: a hole) and the
frames before and after have to agree. e_<mode>: how bright the armor stand in the open and the one below the ship are.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

d = Path(sys.argv[1])
load = lambda f: np.asarray(Image.open(f).convert("RGB"), int)
bad = False
caught = False
for film in ("h_first", "h_again"):
    files = sorted(d.glob(film + "_*.png"))
    if not files:
        sys.exit(f"FAIL: no frames of {film} in {d}")
    red = []
    for f in files:
        im = load(f)
        red.append(int(((im[..., 0] > 60) & (im[..., 0] > 2 * im[..., 1])).sum()))
    red = np.array(red)
    usual = int(np.median(red))
    holes = np.flatnonzero(red < 0.98 * usual)
    # The mesh changes its shade a little when the ship takes over; where that happens says the film caught it.
    looks = [load(f).astype("int16") for f in files]
    steps = [i for i in range(1, len(looks)) if np.abs(looks[i] - looks[i - 1]).max(-1).astype(bool).sum() > 20]
    print(f"{film}: {len(files)} frames, red {red.min()}..{red.max()} (median {usual}), changes at frames {steps[:12]}, "
          f"short of red at {holes[:12].tolist()}")
    bad |= len(holes) > 0
    caught |= bool(steps)
for mode in ("flood", "map", "off"):
    im = load(d / f"e_{mode}.png")
    h, w, _ = im.shape
    half = [im[:, : w // 2], im[:, w // 2:]]
    print(f"e_{mode}: shape {w}x{h}", [round(float(x[h // 3: 5 * h // 6].mean()), 1) for x in half])
if not caught:
    print("no film shows the ship take over")
    bad = True
print("FAIL" if bad else "PASS: nothing went missing")
sys.exit(int(bad))
