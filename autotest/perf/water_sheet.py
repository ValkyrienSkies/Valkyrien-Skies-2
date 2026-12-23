#!/usr/bin/env python3
"""Tile an autotest/water_shaders.txt or water_tank.txt run: a row per pack, a column per view.

  water_sheet.py --dir <results dir> --out <png> [--only bsl,comp] [--views t:top,side]
"""
import argparse
from pathlib import Path

from PIL import Image

ap = argparse.ArgumentParser()
ap.add_argument("--dir", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--only", default="none,bsl,comp,bliss,photon,eclipse")
ap.add_argument("--views", default="w:window,wall,wet", help="screenshot prefix, then the views")
args = ap.parse_args()
prefix, views = args.views.split(":")
views = views.split(",")
packs, w, h = args.only.split(","), 560, 315
sheet = Image.new("RGB", (w * len(views), h * len(packs)))
for y, pack in enumerate(packs):
    for x, view in enumerate(views):
        path = Path(args.dir) / f"{prefix}_{pack}_{view}.png"
        if path.is_file():
            sheet.paste(Image.open(path).convert("RGB").resize((w, h)), (x * w, y * h))
sheet.save(args.out)
