#!/usr/bin/env python3
"""Verdict on an autotest/portrait.txt (or, with --shaders, portrait_shaders.txt) run, from its log and PNGs.

Every portrait is drawn into a cleared off-screen target of its own, so a pixel that is not the clear
colour (all zero) belongs to the portrait and nothing else. That is what makes these checks mean
something: an earlier attempt drew into the world's framebuffer and compared frames of a live world, and
mobs, the moving world and a portrait drawn off-screen were all indistinguishable in its differences.

portrait.txt:
  * each portrait drew, covers a real part of the image and sits inside the frame
  * the ship really turned in the world, and the portrait's silhouette did not (shipyard coordinates)
  * `be` adds the chest, which the chunk mesh leaves out
  * `opaque` drops the stained glass
  * at night, full-bright is brighter than the world-lit portrait
  * a ship the world never meshed gets built once a portrait asks for it

portrait_shaders.txt (--shaders):
  * with a pack on, after the level and mid-level, the portrait matches the one without it
  * and portraits keep working once the pack is switched off

Exit 0 only if every check passes.

    python3 -I autotest/perf/portrait_check.py [--shaders] [--log ...] [--dir ...]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image

REPO = Path(__file__).resolve().parents[2]
RE_LINE = re.compile(
    r"\[autotest\] portrait (\S+): ship (\d+) drew=(\w+) covered=(\d+) of (\d+) "
    r"bbox=(-?\d+),(-?\d+)-(-?\d+),(-?\d+) luminance=([\d.eE+-]+) "
    r"rotation=([\d.eE+-]+),([\d.eE+-]+),([\d.eE+-]+),([\d.eE+-]+)"
)
DRAWN = ["p_noon_fb", "p_noon", "p_be", "p_opaque", "p_midlevel", "p_rot_fb", "p_rot", "p_night", "p_night_fb",
         "p_hidden_later"]
MIN_COVERAGE = 0.01      # of the image
EDGE_MARGIN = 2          # px
MIN_IOU = 0.98
MIN_TURN_DEG = 10.0
NIGHT_GAIN = 1.15
MIN_FEATURE_PX = 100     # the chest, or the glass: pixels it must account for at 256x256

failures: list[str] = []


def check(ok: bool, label: str, detail: str = "") -> None:
    print(f"  [{'PASS' if ok else 'FAIL'}] {label}" + (f" — {detail}" if detail else ""))
    if not ok:
        failures.append(f"{label}: {detail}" if detail else label)


def load(shots: Path, name: str) -> np.ndarray | None:
    path = shots / f"{name}.png"
    if not path.is_file():
        return None
    with Image.open(path) as im:
        return np.asarray(im.convert("RGBA")).astype(np.int16)


def mask(img: np.ndarray) -> np.ndarray:
    return img.any(axis=2)


def parse(log: Path) -> dict[str, dict]:
    rows: dict[str, dict] = {}
    for line in log.read_text(errors="replace").splitlines():
        m = RE_LINE.search(line)
        if m:
            rows[m.group(1)] = {
                "ship": int(m.group(2)), "drew": m.group(3) == "true",
                "covered": int(m.group(4)), "total": int(m.group(5)),
                "bbox": tuple(int(m.group(i)) for i in range(6, 10)), "lum": float(m.group(10)),
                "rot": tuple(float(m.group(i)) for i in range(11, 15)),
            }
    return rows


def drawn(rows: dict, shots: Path, name: str) -> None:
    r = rows.get(name)
    if r is None:
        check(False, f"{name} was drawn", "no log line — the run never reached it")
        return
    side = int(round(r["total"] ** 0.5))
    frac = r["covered"] / r["total"]
    x0, y0, x1, y1 = r["bbox"]
    check(r["drew"], f"{name} drew=true", f"ship {r['ship']}")
    check(frac >= MIN_COVERAGE, f"{name} covers the image", f"{frac:.1%} of pixels (min {MIN_COVERAGE:.0%})")
    inside = r["covered"] > 0 and x0 >= EDGE_MARGIN and y0 >= EDGE_MARGIN \
        and x1 <= side - 1 - EDGE_MARGIN and y1 <= side - 1 - EDGE_MARGIN
    check(inside, f"{name} sits inside the frame", f"bbox {x0},{y0}-{x1},{y1} in {side}x{side}")
    check((shots / f"{name}.png").is_file(), f"{name}.png written")


def main_checks(rows: dict, shots: Path) -> None:
    print("portraits")
    for name in DRAWN:
        drawn(rows, shots, name)

    print()
    print("silhouette under a world rotation")
    for a, b in (("p_noon_fb", "p_rot_fb"), ("p_noon", "p_rot")):
        ra, rb = rows.get(a), rows.get(b)
        if ra and rb:
            dot = min(1.0, abs(sum(x * y for x, y in zip(ra["rot"], rb["rot"]))))
            turn = float(np.degrees(2.0 * np.arccos(dot)))
            check(turn >= MIN_TURN_DEG, f"ship turned in the world between {a} and {b}",
                  f"{turn:.1f} degrees (min {MIN_TURN_DEG:.0f})")
        ia, ib = load(shots, a), load(shots, b)
        if ia is None or ib is None or ia.shape != ib.shape:
            check(False, f"{a} vs {b} comparable", "missing image or size mismatch")
            continue
        ma, mb = mask(ia), mask(ib)
        union = int((ma | mb).sum())
        iou = (int((ma & mb).sum()) / union) if union else 0.0
        check(iou >= MIN_IOU, f"{a} vs {b} silhouette unchanged", f"IoU {iou:.4f} (min {MIN_IOU})")

    print()
    print("layers")
    base, be, opaque = load(shots, "p_noon_fb"), load(shots, "p_be"), load(shots, "p_opaque")
    if base is not None and be is not None:
        added = int((mask(be) & ~mask(base)).sum())
        check(added >= MIN_FEATURE_PX, "`be` draws the chest the chunk mesh leaves out",
              f"{added} pixels covered only with block entities (min {MIN_FEATURE_PX})")
    else:
        check(False, "block-entity pair present")
    if base is not None and opaque is not None:
        changed = int((np.abs(base - opaque).max(axis=2) > 8).sum())
        dropped = int((mask(base) & ~mask(opaque)).sum())
        check(changed >= MIN_FEATURE_PX, "`opaque` leaves the stained glass out",
              f"{changed} pixels differ, {dropped} uncovered (min {MIN_FEATURE_PX} differing)")
    else:
        check(False, "opaque pair present")

    print()
    print("drawn in the middle of the level render")
    same(shots, "p_be", "p_midlevel", "a portrait mid-level matches one after the level")

    print()
    print("full-bright")
    n, nf = rows.get("p_night"), rows.get("p_night_fb")
    if n and nf:
        gain = nf["lum"] / n["lum"] if n["lum"] > 0 else float("inf")
        check(gain >= NIGHT_GAIN, "full-bright is brighter than world light at night",
              f"luminance {nf['lum']:.1f} vs {n['lum']:.1f} (x{gain:.2f}, min x{NIGHT_GAIN})")
    else:
        check(False, "night pair present")

    print()
    print("a ship the world never meshed")
    first = rows.get("p_hidden_first")
    if first:
        print(f"  [info] first request: drew={first['drew']} covered={first['covered']} "
              "(empty is expected if nothing had built it yet)")
    else:
        check(False, "p_hidden_first was drawn", "no log line")
    # p_hidden_later is in DRAWN: it must have drawn once the request got the ship built.


def same(shots: Path, a: str, b: str, label: str, max_mean_delta: float | None = None) -> None:
    """Silhouettes agree (IoU), and, when a colour bound is given, so do the pixels inside them."""
    ia, ib = load(shots, a), load(shots, b)
    if ia is None or ib is None or ia.shape != ib.shape:
        check(False, f"{label}: {a} vs {b} comparable", "missing image or size mismatch")
        return
    ma, mb = mask(ia), mask(ib)
    union = int((ma | mb).sum())
    iou = (int((ma & mb).sum()) / union) if union else 0.0
    check(iou >= MIN_IOU, f"{label} — silhouette", f"{a} vs {b}: IoU {iou:.4f} (min {MIN_IOU})")
    if max_mean_delta is not None:
        both = ma & mb
        delta = float(np.abs(ia[..., :3] - ib[..., :3])[both].mean()) if both.any() else 255.0
        check(delta <= max_mean_delta, f"{label} — colour",
              f"mean channel difference {delta:.2f} inside the silhouette (max {max_mean_delta})")


def shader_checks(rows: dict, shots: Path) -> None:
    print("portraits")
    for name in ("p_before_shaders", "p_with_shaders", "p_with_shaders_mid", "p_after_shaders"):
        drawn(rows, shots, name)
    print()
    print("a shader pack does not change the portrait")
    # Full-bright and block entities in every shot, so the only thing that changes between them is the pack:
    # the portrait is drawn by VS's own program from the pack's meshes, and must come out the same.
    same(shots, "p_before_shaders", "p_with_shaders", "with the pack on, after the level", 6.0)
    same(shots, "p_before_shaders", "p_with_shaders_mid", "with the pack on, mid-level", 6.0)
    same(shots, "p_before_shaders", "p_after_shaders", "with the pack off again", 6.0)
    if (shots / "p_with_shaders_world.png").is_file():
        print("  [info] p_with_shaders_world.png: the world right after a mid-level portrait — look at it")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--log", default=str(REPO / "forge/run/logs/latest.log"))
    ap.add_argument("--dir", default=str(REPO / "forge/run/screenshots"))
    ap.add_argument("--shaders", action="store_true", help="check a portrait_shaders.txt run")
    args = ap.parse_args()
    log, shots = Path(args.log), Path(args.dir)
    if not log.is_file():
        print(f"no log at {log}")
        return 1
    rows = parse(log)
    (shader_checks if args.shaders else main_checks)(rows, shots)

    print("\nGL errors")
    counts = re.findall(r"\[autotest\] gl errors: (-?\d+)", log.read_text(errors="replace"))
    if not counts:
        check(False, "the run logged its GL error count", "no `[autotest] gl errors:` line — did it finish?")
    elif int(counts[-1]) < 0:
        check(False, "the driver reports GL errors", "GL_KHR_debug missing, errors were not counted")
    else:
        check(int(counts[-1]) == 0, "no GL errors during the run",
              f"{counts[-1]} reported; the first 20 are logged as `[autotest] GL error` with a stack trace")

    print()
    if failures:
        print(f"FAIL — {len(failures)} check(s) failed")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("PASS — every check passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
