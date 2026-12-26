#!/usr/bin/env python3
"""Tile an autotest/ship_images.txt run, with its masks.

  ship_images_sheet.py <results dir> <out.png>
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

files = sorted(Path(sys.argv[1]).glob("i_*.png")) + sorted(Path(sys.argv[1]).glob("m_*.png"))
sheet = Image.new("RGB", (4 * 480, (len(files) + 3) // 4 * 270))
for n, f in enumerate(files):
    im = Image.open(f).convert("RGB").resize((480, 270))
    ImageDraw.Draw(im).text((6, 6), f.stem, fill="red")
    sheet.paste(im, (n % 4 * 480, n // 4 * 270))
sheet.save(sys.argv[2])
