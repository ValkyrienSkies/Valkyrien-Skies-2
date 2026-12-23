#!/usr/bin/env python3
"""Pixels that differ between two screenshots of a scene, against how much the scene changes by itself.

  shot_diff.py <dir> <scene>...

For each scene <dir> holds g_<scene>_on.png, _on2.png and _off.png: drawn one way, the same way again a moment later (the
control: clouds, animated textures, rounding), and the other way. Every differing pixel counts, the sky's too. "only by the
switch" are those that differ from both of the first two by more than they differ from each other: what the switch did.
"""
import sys
from PIL import Image

folder, scenes = sys.argv[1], sys.argv[2:]
bad = 0
for scene in scenes:
    on, on2, off = (Image.open(f"{folder}/g_{scene}_{m}.png").convert("RGB").tobytes() for m in ("on", "on2", "off"))
    def dist(a, b, i): return max(abs(a[i] - b[i]), abs(a[i + 1] - b[i + 1]), abs(a[i + 2] - b[i + 2]))
    switch, control, only = [0] * 256, [0] * 256, [0] * 256
    for i in range(0, len(on), 3):
        if on[i:i + 3] == off[i:i + 3] == on2[i:i + 3]: continue
        d, c = dist(on, off, i), dist(on, on2, i)
        switch[d] += 1; control[c] += 1
        only[max(0, min(d, dist(on2, off, i)) - c)] += 1
    show = lambda h: f"{sum(h[1:]):6} (over 1: {sum(h[2:]):4}, worst {max((v for v in range(256) if h[v] and v), default=0):3})"
    print(f"{scene:8} switch {show(switch)}   control {show(control)}   only by the switch {show(only)}")
    bad += sum(only[3:])
print("PASS" if bad == 0 else f"FAIL: {bad} pixels changed by more than 2 levels by the switch alone")
sys.exit(bad != 0)
