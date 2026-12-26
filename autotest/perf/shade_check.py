#!/usr/bin/env python3
"""Check an autotest/shade.txt run.

Face shade: each portrait is a full-bright ship of one uniformly textured block, seen from the side its +Y, +X and -Z
faces face. Its covered pixels should form three brightness levels in vanilla's face shades, 1.0 (up), 0.8 (north),
0.6 (east). A ship whose face shade went missing shows one level.

AO occluders: the occluder count must not grow when a glowstone ship arrives (a light-emitting block casts no AO) and
must grow by one for a stone one.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image

EXPECTED = [1.0, 0.8, 0.6]
TOLERANCE = 0.05
MIN_PEAK_SHARE = 0.04   # of the covered pixels
MIN_SEPARATION = 15     # luminance steps between two face levels; the closest pair, 0.8 and 0.6 of ~210, is ~42

failures: list[str] = []


def check(ok: bool, label: str, detail: str = "") -> None:
    print(f"  [{'PASS' if ok else 'FAIL'}] {label}" + (f" — {detail}" if detail else ""))
    if not ok:
        failures.append(f"{label}: {detail}" if detail else label)


def levels(path: Path) -> tuple[list[float], int]:
    with Image.open(path) as im:
        img = np.asarray(im.convert("RGBA")).astype(np.float32)
    covered = img[..., :3].any(axis=2)
    lum = img[..., :3][covered].mean(axis=1)
    hist, _ = np.histogram(lum, bins=256, range=(0, 256))
    # Merge each bin with its neighbours so a texture's grain does not split one face into several peaks.
    smooth = np.convolve(hist, np.ones(7), mode="same")
    peaks = []
    for i in range(1, 255):
        if smooth[i] >= smooth[i - 1] and smooth[i] > smooth[i + 1] and smooth[i] >= MIN_PEAK_SHARE * lum.size:
            peaks.append((smooth[i], i))
    # Greedily, biggest first, skipping a peak within MIN_SEPARATION of one already taken: a grainy texture
    # (smooth quartz) gives one face two neighbouring peaks.
    chosen: list[int] = []
    for _, i in sorted(peaks, reverse=True):
        if all(abs(i - c) >= MIN_SEPARATION for c in chosen):
            chosen.append(i)
        if len(chosen) == 3:
            break
    top = sorted(chosen, reverse=True)
    return ([t / top[0] for t in top] if top else []), int(lum.size)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--log", required=True)
    ap.add_argument("--dir", required=True)
    args = ap.parse_args()
    shots = Path(args.dir)

    print("face shade (brightness levels relative to the brightest)")
    for name in ("s_concrete", "s_slab"):
        path = shots / f"{name}.png"
        if not path.is_file():
            check(False, f"{name}.png written")
            continue
        found, covered = levels(path)
        text = " ".join(f"{v:.2f}" for v in found)
        ok = len(found) == 3 and all(abs(a - b) <= TOLERANCE for a, b in zip(found, EXPECTED))
        check(ok, f"{name}: three face shades 1.0 / 0.8 / 0.6", f"{text} over {covered} px")

    print("\nAO occluders")
    counts: dict[str, int] = {}
    mark = None
    for line in Path(args.log).read_text(errors="replace").splitlines():
        if m := re.search(r"\[autotest\] MARK: occluders (.+)$", line):
            mark = m.group(1).strip()
        elif (m := re.search(r"\[autotest\] occluders (\d+):", line)) and mark:
            counts[mark] = int(m.group(1))
            mark = None
    base, glow, stone = (counts.get(k) for k in ("three ships", "plus glowstone", "plus stone"))
    print(f"  counts: {counts}")
    if None in (base, glow, stone):
        check(False, "all three occluder counts logged")
    else:
        check(glow == base, "a glowstone ship casts no AO", f"{base} -> {glow}")
        check(stone == glow + 1, "a stone ship casts AO", f"{glow} -> {stone}")

    m = re.findall(r"\[autotest\] gl errors: (-?\d+)", Path(args.log).read_text(errors="replace"))
    check(bool(m) and m[-1] == "0", "no GL errors", m[-1] if m else "not logged")

    print()
    if failures:
        print(f"FAIL — {len(failures)}")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
