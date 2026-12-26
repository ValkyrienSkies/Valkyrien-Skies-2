#!/usr/bin/env python3
"""Whether ships over a limit fade: budget_check.py <results dir> [sheet.png], on the shots of an autotest/ship_budget.txt run.

b_<what>_<n>_few is the scene with too little of something, _all with enough of it. A ship that goes without is off from what it
should be; one that is about to, less so. As the camera moves on by a fifth of a block a step, no part of the picture may go from right to
wrong, or back, at once. For each tile of 32 by 32 pixels this takes how far off it is on average, and compares that with the tiles
around it in the step before, since the picture moves on. FAIL when a tile steps by more than 10 of 255: a ship that goes at once is
30 to 50, and one that comes out from behind another no more than 7.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.ndimage import maximum_filter, minimum_filter

d = Path(sys.argv[1])
groups = {}
for few in sorted(d.glob("b_*_few.png")):
    _, what, n, _ = few.stem.split("_")
    groups.setdefault(what, []).append(few)
if not groups:
    sys.exit(f"FAIL: no shots in {d}")
load = lambda p: np.asarray(Image.open(p).convert("RGB"), np.int16)
bad, sheet = False, []
for what, shots in groups.items():
    offs, means, worst = [], [], 0.0
    for few in shots:
        a, b = load(few), load(few.with_name(few.name.replace("_few", "_all")))
        off = np.abs(a - b).max(-1).astype(float)
        # Clouds and end rods' sparks move between the two; none of the ships are blue or white.
        off[(a[..., 2] > a[..., 0] + 8) | (b[..., 2] > b[..., 0] + 8) | (a.min(-1) > 170) | (b.min(-1) > 170)] = 0
        h, w = off.shape
        offs.append(off[:h // 32 * 32, :w // 32 * 32].reshape(h // 32, 32, w // 32, 32).mean((1, 3)))
        means.append(off.mean())
        if len(sheet) < 12 and shots.index(few) % 5 == 0:
            sheet.append(np.hstack([load(few), load(few.with_name(few.name.replace("_few", "_all"))),
                                    np.repeat(np.clip(off * 6, 0, 255)[..., None], 3, -1).astype(np.int16)]))
    for a, b in zip(offs, offs[1:]):
        step = np.maximum(b - maximum_filter(a, 3), minimum_filter(a, 3) - b)
        worst = max(worst, step.max())
    print(what, "off by, all of the picture:", " ".join(f"{m:.2f}" for m in means), "| worst tile", round(max(o.max() for o in offs), 1),
          "| worst step", round(worst, 1), "FAIL" if worst > 10 else "")
    bad |= worst > 10
if len(sys.argv) > 2:
    Image.fromarray(np.vstack(sheet).astype("uint8")).reduce(3).save(sys.argv[2])
print("FAIL" if bad else "PASS")
sys.exit(bad)
