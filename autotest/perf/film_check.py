#!/usr/bin/env python3
"""Flicker in the films of an autotest/film_motion.txt run: film_check.py <results dir> [sheet.png]

Of three frames in a row the middle one should lie between the other two. For every pixel, how far outside of them it is, in
0..255: a surface that brightens or dims steadily, and an edge that passes, both give 0, a flicker its height. Edges of
blocks that cross a pixel for one frame count too, so the far end is left to the sheet: per film a frame, and the worst of every
pixel times 12.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

d = Path(sys.argv[1])
films = sorted({f.stem.rsplit("_", 1)[0] for f in d.glob("f_*_*.png")})
cells = []
for film in films:
    im = np.stack([np.asarray(Image.open(f).convert("L"), np.int16) for f in sorted(d.glob(film + "_[0-9]*.png"))])
    # A frame that repeats the last one would hide what the last one had.
    taken = len(im)
    im = im[[True] + [bool((im[i] != im[i - 1]).any()) for i in range(1, len(im))]]
    if len(im) < 3:
        print(f"{film:10} all {taken} frames the same")
        continue
    a, b, c = im[:-2], im[1:-1], im[2:]
    out = np.maximum(np.maximum(b - np.maximum(a, c), np.minimum(a, c) - b), 0)
    step = np.abs(np.diff(im, axis=0))
    worst = out.max(0)
    print(f"{film:10} {len(im):3} different of {taken} frames   flicker over 2: {(out > 2).sum() / len(out):9.1f} px a frame, over 8: {(out > 8).sum() / len(out):8.1f}   "
          f"worst frame {(out > 2).sum((1, 2)).max():6} px (after {int((out > 2).sum((1, 2)).argmax()) + 1})   changed from one frame to the next, over 1: {(step > 1).sum() / len(step):9.1f}")
    cells.append((film, im[len(im) // 2].astype("uint8"), np.clip(worst * 12, 0, 255).astype("uint8")))
if len(sys.argv) > 2:
    w, h = 640, 360
    sheet = Image.new("L", (2 * w, h * len(cells)))
    for i, (film, frame, worst) in enumerate(cells):
        for x, im in enumerate((frame, worst)):
            sheet.paste(Image.fromarray(im).resize((w, h)), (x * w, i * h))
        ImageDraw.Draw(sheet).text((5, i * h + 5), film, fill=0)
    sheet.save(sys.argv[2])
