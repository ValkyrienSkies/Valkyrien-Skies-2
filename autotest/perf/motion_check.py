#!/usr/bin/env python3
"""Compare the shots of an autotest/motion_exact.txt run: motion_check.py <results dir> [sheet.png]

Every shot m_<pose>_<view>_<n> has to equal m_<pose>_<view>_0. Prints how many pixels differ, by how much at most, and how many by
more than 1 of 255. Specks are counted apart: pixels far off with none beside them, where a hairline gap between two blocks
of the floor lets the sky through (Sodium 0.5 has those without any ship).

PASS allows rounding: off by 1 in at most one of 1000 pixels. A point's position comes to the shader with other last bits as
the floor's blocks fall differently under it, and where a shade is on the edge between two of the 256 that can tip it over. The sheet shows, per view, shot 0 and each other's difference from it, times 20.
"""
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

d = Path(sys.argv[1])
views = {}
for f in sorted(d.glob("m_*.png")):
    view, n = re.match(r"m_(.*)_(\d+)$", f.stem).groups()
    views.setdefault(view, []).append((int(n), f))
if not views:
    sys.exit(f"FAIL: no shots in {d}")
load = lambda f: np.asarray(Image.open(f).convert("RGB"), int)
rows, bad, exact = [], False, True
for view, shots in views.items():
    shots.sort()
    first = load(shots[0][1])
    row = [first.astype("uint8")]
    for n, f in shots[1:]:
        diff = np.abs(load(f) - first).max(-1)
        far = np.pad(diff > 1, 1)
        beside = sum(np.roll(far, (y, x), (0, 1)).astype(int) for y in (-1, 0, 1) for x in (-1, 0, 1)) - far
        speck = (far & (beside <= 1))[1:-1, 1:-1]
        rest = np.where(speck, 0, diff)
        exact &= not rest.any()
        bad |= rest.max() > 1 or np.count_nonzero(rest) > rest.size // 1000
        print(f"{view:15} {n}: {np.count_nonzero(rest):7} px differ, by up to {rest.max():3}   >1: {(rest > 1).sum():6}   specks: {speck.sum()}")
        row.append(np.repeat(np.clip(diff * 20, 0, 255)[..., None], 3, -1).astype("uint8"))
    rows.append((view, row))
if len(sys.argv) > 2:
    w, h = 320, 180
    sheet = Image.new("RGB", (w * max(len(r) for _, r in rows), h * len(rows)))
    for y, (view, row) in enumerate(rows):
        for x, im in enumerate(row):
            sheet.paste(Image.fromarray(im).resize((w, h), Image.BOX), (x * w, y * h))
        ImageDraw.Draw(sheet).text((4, y * h + 4), view, fill="red")
    sheet.save(sys.argv[2])
print("FAIL" if bad else "PASS: all shots identical" if exact else "PASS: all shots identical but for rounding")
sys.exit(int(bad))
