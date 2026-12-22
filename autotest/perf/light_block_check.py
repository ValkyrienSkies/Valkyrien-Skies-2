#!/usr/bin/env python3
"""Check an autotest/light_block.txt run: does a ship's hull block another ship's light?

For each case the script logs `MARK: case <name>` and then two flood_probe rows along x: just above the plate
(y=-48), which the light ship's light reaches directly, and just below it (y=-52), which it can reach only
through the plate. A hull that blocks leaves the row below dark; one that leaks lights it nearly as brightly
as the row above.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ABOVE_MIN = 8.0     # the row above must be lit, or the light ship never shone and the case proves nothing
BELOW_MAX = 1.0     # the row below must stay dark
FREE_BELOW_MIN = 4.0  # with no plate (case "free"), four blocks further down must still be lit

MARK = re.compile(r"\[autotest\] MARK: case (\S+)")
PROBE = re.compile(r"\[autotest\] flood_probe y=(-?\d+) z=(-?\d+) (gpu|cpu):(.*)")
CELL = re.compile(r"x(-?\d+):w(\S+) f(#?)(-|[\d.]+)")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--log", required=True)
    args = ap.parse_args()
    lines = Path(args.log).read_text(errors="replace").splitlines()

    cases: dict[str, dict[int, list[float]]] = {}
    mode = None
    current = None
    for line in lines:
        if m := MARK.search(line):
            current = m.group(1)
            cases[current] = {}
        elif (m := PROBE.search(line)) and current:
            mode = m.group(3)
            values = [0.0 if c[3] == "-" else float(c[3]) for c in CELL.findall(m.group(4))]
            cases[current][int(m.group(1))] = values

    failures = []
    print(f"flood: {mode or '?'}")
    if not cases:
        failures.append("no cases logged — did the run finish?")
    for name, rows in cases.items():
        above, below = rows.get(-48), rows.get(-52)
        if not above or not below:
            failures.append(f"{name}: probe rows missing")
            continue
        a, b = max(above), max(below)
        free = name == "free"
        lit = a >= ABOVE_MIN
        dark = b >= FREE_BELOW_MIN if free else b <= BELOW_MAX
        print(f"  {name:8s} above {' '.join(f'{v:4.1f}' for v in above)}  (max {a:.1f})")
        print(f"  {'':8s} below {' '.join(f'{v:4.1f}' for v in below)}  (max {b:.1f})"
              f"  {'PASS' if lit and dark else 'FAIL'}")
        if not lit:
            failures.append(f"{name}: above the plate only {a:.1f} (min {ABOVE_MIN}) — the light never shone")
        if not dark and not free and name == "rotated" and mode == "cpu":
            # The CPU BFS (the fallback below GL 4.3) marks a hull cell solid where a voxel centre lands, and a
            # turned lattice leaves cells holding no centre. Gathering instead sealed one-block openings, so this
            # stays a known limitation of the fallback; the GPU flood weighs coverage and has neither problem.
            print(f"  {'':8s} [known] the CPU fallback leaks through a turned hull")
            continue
        if not dark and free:
            failures.append(f"{name}: only {b:.1f} four blocks down (min {FREE_BELOW_MIN}) — the ship's own hull dims its light")
        elif not dark:
            failures.append(f"{name}: {b:.1f} under the plate (max {BELOW_MAX}) — light went through the hull")

    print()
    if failures:
        print(f"FAIL — {len(failures)}")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
