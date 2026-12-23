#!/usr/bin/env python3
"""Pixels that differ between two sets of screenshots, sky and clouds left out.

  shot_diff.py <dir a> <dir b> <name.png>...
"""
import sys
from PIL import Image, ImageChops
a, b, names = sys.argv[1], sys.argv[2], sys.argv[3:]
for name in names:
    x, y = (Image.open(f"{d}/{name}").convert("RGB") for d in (a, b))
    diff = ImageChops.difference(x, y)
    mask = diff.convert("L").point(lambda v: 255 if v > 2 else 0)
    count, worst = 0, 0
    if mask.getbbox():
        dp, xp, yp, mp = diff.load(), x.load(), y.load(), mask.load()
        l, t, r, d = mask.getbbox()
        for j in range(t, d):
            for i in range(l, r):
                if mp[i, j] and not (xp[i, j][2] > xp[i, j][0] and yp[i, j][2] > yp[i, j][0]):
                    count += 1; worst = max(worst, *dp[i, j])
    print(f"{name:28} {count:7} pixels differ, by at most {worst}")
