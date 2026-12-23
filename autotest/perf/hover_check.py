#!/usr/bin/env python3
"""How evenly the shade under a moving ship changes in an autotest/hover_shadow.txt run: hover_check.py <results dir> [<other dir> ...]

Over the pixels of the floor that show in every shot of a series: the biggest change of a pixel from one shot (a sixteenth of a
block) to the next, and the biggest step between neighbouring pixels along a row, both in 0..255.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

for d in sys.argv[1:]:
    print(d)
    for series in ("x", "y"):
        im = np.stack([np.asarray(Image.open(f).convert("RGB"), float) for f in sorted(Path(d).glob(f"h_{series}_*.png"))])
        grey = (im.max(-1) - im.min(-1) < 14).all(0)  # white concrete in all shots: neither planks nor sky nor grass
        grey[: im.shape[1] // 2] = False
        lum = im.mean(-1)
        jump = np.abs(np.diff(lum, axis=0))[:, grey]
        side = np.abs(np.diff(lum, axis=2))[:, grey[:, 1:] & grey[:, :-1]]
        print(f"  {series}: {grey.sum()} px   change per shot: worst {jump.max():.0f}, 99.9th percentile {np.percentile(jump, 99.9):.1f}, "
              f"mean {jump.mean():.2f}   step between pixels: 99.9th percentile {np.percentile(side, 99.9):.1f}")
