#!/usr/bin/env python3
"""Check an autotest/ship_shadows.txt run: does a ship's shadow on the ground move evenly with the ship?

The cube moves +x in eighths of a block. Each screenshot's ground band gives one brightness profile across the
screen; the shadow's position is the darkness-weighted centre of it. A shadow that follows the ship moves by the same
amount every step. A grid-locked one stays put and jumps: its largest step is several times the mean one.

  shadow_grid_check.py --dir <screenshot dir> [--rows 0.47:0.495] [--mode flood]
"""
import argparse
import sys
from pathlib import Path

import numpy as np
from PIL import Image

STEPS = [f"{i * 125:04d}" for i in range(9)]
MAX_UNEVEN = 1.6  # largest single step over the mean step


COLS = (0.40, 0.65)  # past these the white floor ends in grass


def centre(path: Path, r0: float, r1: float):
    img = np.asarray(Image.open(path).convert("RGB")).astype(np.float64)
    h = img.shape[0]
    w = img.shape[1]
    profile = img[int(h * r0):int(h * r1), int(w * COLS[0]):int(w * COLS[1])].mean(axis=(0, 2))
    lit = np.percentile(profile, 90)
    dark = np.clip(lit - profile - 1.0, 0, None)
    if dark.sum() < 50:
        return None
    return (dark * np.arange(profile.size)).sum() / dark.sum(), lit, profile.min()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dir", required=True)
    ap.add_argument("--rows", default="0.47:0.495", help="ground band as fractions of the image height")
    ap.add_argument("--mode", action="append", help="flood, map (default: both)")
    args = ap.parse_args()
    r0, r1 = (float(v) for v in args.rows.split(":"))
    ok = True
    for mode in args.mode or ["flood", "map"]:
        found = [centre(Path(args.dir) / f"{mode}_{s}.png", r0, r1) for s in STEPS]
        if any(f is None for f in found):
            print(f"{mode}: FAIL, no shadow at steps {[s for s, f in zip(STEPS, found) if f is None]}")
            ok = False
            continue
        steps = np.diff([f[0] for f in found])
        mean = steps.mean()
        uneven = np.abs(steps).max() / max(abs(mean), 1e-6)
        good = uneven <= MAX_UNEVEN
        ok &= good
        print(f"{mode}: {'PASS' if good else 'FAIL'} steps px {np.round(steps, 1).tolist()} mean {mean:.1f}, "
              f"largest/mean {uneven:.2f}; lit {found[0][1]:.0f} darkest {found[0][2]:.0f}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
