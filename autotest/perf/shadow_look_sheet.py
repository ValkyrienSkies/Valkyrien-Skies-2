#!/usr/bin/env python3
"""Tile an autotest/shadow_look.txt run: shadow_look_sheet.py <results dir> <out.png> [name prefix]"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

files = sorted(Path(sys.argv[1]).glob((sys.argv[3] if len(sys.argv) > 3 else "s_") + "*.png"))
sheet = Image.new("RGB", (3 * 640, (len(files) + 2) // 3 * 360))
for n, f in enumerate(files):
    im = Image.open(f).convert("RGB").resize((640, 360))
    ImageDraw.Draw(im).text((6, 6), f.stem, fill="red")
    sheet.paste(im, (n % 3 * 640, n // 3 * 360))
sheet.save(sys.argv[2])
