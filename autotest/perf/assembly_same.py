#!/usr/bin/env python3
"""Compares two directories of autotest-state-*.txt, as assembly_same.txt writes them: what differs, line by line."""
import collections, pathlib, re, sys
a, b = map(pathlib.Path, sys.argv[1:3])
names = sorted(p.name for p in a.glob("autotest-state-*.txt"))
assert names and names == sorted(p.name for p in b.glob("autotest-state-*.txt")), "the runs wrote different files"
total = 0
for name in names:
    x, y = ((d / name).read_text().splitlines() for d in (a, b))
    gone, new = collections.Counter(x) - collections.Counter(y), collections.Counter(y) - collections.Counter(x)
    total += sum(gone.values()) + sum(new.values())
    print(f"{name}: {len(x)} / {len(y)} lines, {sum(gone.values())} only in the first, {sum(new.values())} only in the second")
    for mark, lines in (("-", gone), ("+", new)):
        for line in sorted(lines)[: int(sys.argv[3]) if len(sys.argv) > 3 else 12]:
            print("  ", mark, line[:260])
print("SAME" if total == 0 else f"{total} lines differ")
sys.exit(total != 0)
