#!/usr/bin/env python3
"""Tile one pack of an autotest/water_offgrid.txt run: a row per view, grid pose left, turned pose right.

  offgrid_sheet.py --dir <screenshots> --pack bsl --out <png> [--views top,low]
"""
import argparse
from pathlib import Path

from PIL import Image

ap = argparse.ArgumentParser()
ap.add_argument("--dir", required=True)
ap.add_argument("--pack", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--views", default="top,low,boat,sub,wall,out")
args = ap.parse_args()
views, w, h = args.views.split(","), 800, 450
sheet = Image.new("RGB", (w * 2, h * len(views)))
for y, view in enumerate(views):
    for x, pose in enumerate(("grid", "turned")):
        path = Path(args.dir) / f"o_{args.pack}_{pose}_{view}.png"
        if path.is_file():
            sheet.paste(Image.open(path).convert("RGB").resize((w, h)), (x * w, y * h))
sheet.save(args.out)
