#!/usr/bin/env python3
"""Tile autotest/offgrid_wedges.txt runs: a row per run and mode, a column per view. Dark views are brightened alike.

  wedge_sheet.py --out <png> <results dir>:<mode> ...
"""
import sys
from PIL import Image, ImageDraw, ImageEnhance

out, rows = sys.argv[sys.argv.index("--out") + 1], [a for a in sys.argv[1:] if ":" in a]
views = ["boat", "sub", "wall"]
sheet = Image.new("RGB", (640 * len(views), 360 * len(rows)))
for y, row in enumerate(rows):
    directory, mode = row.rsplit(":", 1)
    for x, view in enumerate(views):
        image = Image.open(f"{directory}/k_{mode}_{view}.png").convert("RGB").resize((640, 360))
        if view != "boat": image = ImageEnhance.Brightness(image).enhance(2.5)
        ImageDraw.Draw(image).text((8, 8), f"{directory.split('/')[-1]} {mode} {view}", fill="red")
        sheet.paste(image, (x * 640, y * 360))
sheet.save(out)
