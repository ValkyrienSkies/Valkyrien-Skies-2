#!/usr/bin/env python3
"""How dark an autotest/corner_twin.txt corner gets, in world blocks and in ships.

  corner_twin_check.py --dir <results dir> [--packs none,bsl,comp] [--sheet out.png]

Along a horizontal line through the vertical edge (the *_edge views): each wall's open brightness, the brightness at the
edge, and their ratio. A ship passes when its ratios are within 0.05 of the world twin's. Under a pack the turned ship is
judged by its left wall only: the sun lights the world twin's right wall and not the turned one.
"""
import argparse
from pathlib import Path

from PIL import Image, ImageDraw

ap = argparse.ArgumentParser()
ap.add_argument("--dir", required=True)
ap.add_argument("--packs", default="none,bsl,comp")
ap.add_argument("--sheet")
args = ap.parse_args()
failed = False
for pack in args.packs.split(","):
    reference = None
    for twin in ("world", "ship", "turned"):
        im = Image.open(Path(args.dir) / f"c_{pack}_{twin}_edge.png").convert("L")
        w, h = im.size
        y = h // 2
        line = [sorted(im.getpixel((x, yy)) for yy in range(y - 4, y + 5))[4] for x in range(w)]
        middle = min(range(w // 3, 2 * w // 3), key=lambda x: line[x])
        left, right = max(line[w // 8:middle]), max(line[middle:7 * w // 8])
        ratios = min(line[max(0, middle - 12):middle - 1]) / left, min(line[middle + 2:middle + 13]) / right
        verdict = ""
        if reference is None:
            reference = ratios
        else:
            walls = 1 if twin == "turned" and pack != "none" else 2
            ok = all(abs(a - b) <= 0.05 for a, b in list(zip(ratios, reference))[:walls])
            failed |= not ok
            verdict = "PASS" if ok else "FAIL"
        print(f"{pack:8} {twin:7} open {left:3} | {right:3}  edge/open {ratios[0]:.2f} | {ratios[1]:.2f}  {verdict}")
if args.sheet:
    packs, twins = args.packs.split(","), ("world", "ship", "turned")
    sheet = Image.new("RGB", (560 * 3, 315 * 2 * len(packs)))
    for i, pack in enumerate(packs):
        for j, view in enumerate(("corner", "edge")):
            for x, twin in enumerate(twins):
                im = Image.open(Path(args.dir) / f"c_{pack}_{twin}_{view}.png").convert("RGB").resize((560, 315))
                ImageDraw.Draw(im).text((6, 6), f"{pack} {twin}", fill="red")
                sheet.paste(im, (560 * x, 315 * (2 * i + j)))
    sheet.save(args.sheet)
raise SystemExit(1 if failed else 0)
