#!/usr/bin/env python3
"""Summarise autotest/perf/guard_ab.sh: per side, the median fps and server tick time over every MOVE sample, and
the double transforms the guard saw by the end of each run (and per second over the MOVE window)."""
import re
import statistics
import sys
from pathlib import Path

LINE = re.compile(r"\[(\d+)\w+(\d{4}) (\d+):(\d+):([\d.]+)\].*\[autotest\] perf (?:MOVE|perf): fps=(\d+) mspt=([\d.]+|n/a) "
                  r"doubleTransforms=(\d+|n/a)")


def main() -> int:
    base = Path(sys.argv[1])
    sides: dict[str, dict[str, list]] = {}
    for run in sorted(base.glob("[AB]-*")):
        log = run / "latest.log"
        if not log.is_file():
            continue
        side = run.name.split("-")[0]
        rows = [LINE.search(l) for l in log.read_text(errors="replace").splitlines()]
        rows = [m for m in rows if m]
        if not rows:
            print(f"{run.name}: no MOVE samples")
            continue
        s = sides.setdefault(side, {"fps": [], "mspt": [], "doubles": [], "rate": []})
        s["fps"] += [int(m.group(6)) for m in rows]
        s["mspt"] += [float(m.group(7)) for m in rows if m.group(7) != "n/a"]
        if rows[-1].group(8) != "n/a":
            first, last = rows[0], rows[-1]
            t = lambda m: int(m.group(3)) * 3600 + int(m.group(4)) * 60 + float(m.group(5))
            s["doubles"].append(int(last.group(8)))
            if t(last) > t(first):
                s["rate"].append((int(last.group(8)) - int(first.group(8))) / (t(last) - t(first)))
    sides_txt = base / "sides.txt"
    if sides_txt.is_file():
        print(sides_txt.read_text().strip())
    for side in sorted(sides):
        s = sides[side]
        med = lambda v: f"{statistics.median(v):.2f}" if v else "n/a"
        mean = lambda v: f"{statistics.mean(v):.2f}" if v else "n/a"
        print(f"{side}: fps median {med(s['fps'])} mean {mean(s['fps'])} (n={len(s['fps'])}), "
              f"mspt median {med(s['mspt'])} mean {mean(s['mspt'])}, "
              f"double transforms per run {s['doubles'] or 'n/a'}, per second while moving {med(s['rate'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
