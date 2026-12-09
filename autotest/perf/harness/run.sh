#!/usr/bin/env bash
# Offline measurement of the ship light storages' per-frame cost while a jenga tower scatters, old code
# (before the GPU-copy growth, the column-cached section copy and the slot-sized flood buffers) against the
# working tree.
# No game client and no GPU; see src/LightStallHarness.java for what is and isn't measured.
#
#   usage: autotest/perf/harness/run.sh [speeds b/s...]     (default: 2 4 8)
#
# Results are appended to autotest/perf/results/light_stall.txt.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
source "$H/env.sh"
SPEEDS=("$@"); [ $# -eq 0 ] && SPEEDS=(2 4 8)
OUT="$R/autotest/perf/results/light_stall.txt"
PKG=common/src/main/java/org/valkyrienskies/mod/compat/sodium/shader

rm -rf "$B/old-src" "$B/old"; mkdir -p "$B/old-src" "$B/old"
# Old code: the light storage as committed, and the flood storage with its pre-fix grow (the slot-sized
# buffers are the harness's choice of accounting, so the rest of that class can stay current).
(cd "$R" && git show "HEAD:$PKG/VsShipLightStorage.java") > "$B/old-src/VsShipLightStorage.java"
python3 - "$R/$PKG/VsWorldFromShipLightStorage.java" "$B/old-src/VsWorldFromShipLightStorage.java" <<'PY'
import sys
s = open(sys.argv[1]).read()
new = """        final long newPtr;
        if (gpuMode) {
            // The compute passes fill the sections on the GPU and nothing reads this arena, so skip
            // copying it (tens of MB at a thousand sections). Zeroed reads as unlit should the CPU path
            // take over before every section is rewritten.
            newPtr = MemoryUtil.nmemCalloc(newCapacity, SECTION_SIZE_BYTES);
        } else {
            newPtr = MemoryUtil.nmemAlloc((long) newCapacity * SECTION_SIZE_BYTES);
            MemoryUtil.memCopy(arenaPtr, newPtr, (long) capacity * SECTION_SIZE_BYTES);
        }"""
old = """        long newPtr = MemoryUtil.nmemAlloc((long) newCapacity * SECTION_SIZE_BYTES);
        MemoryUtil.memCopy(arenaPtr, newPtr, (long) capacity * SECTION_SIZE_BYTES);"""
assert s.count(new) == 1, "VsWorldFromShipLightStorage.grow no longer matches; update run.sh"
open(sys.argv[2], "w").write(s.replace(new, old))
PY
"$JAVA_HOME/bin/javac" -nowarn -cp "$FORGE_MC:$LIBS:$COMMON" -d "$B/old" "$B/old-src"/*.java 2>&1 | grep -v "^Note:" || true

{
    echo "== $(date '+%F %T')  $(cd "$R" && git rev-parse --short HEAD) + working tree"
    for s in "${SPEEDS[@]}"; do
        for variant in old new; do
            cp="$RUN_CP"; [ "$variant" = old ] && cp="$B/old:$RUN_CP"
            "$JAVA_HOME/bin/java" -Xmx4g -cp "$cp" LightStallHarness "$variant" "$s" 2>&1 \
                | grep -E "^(#|old|new)|Exception|Error|at LightStall|at Harness" | grep -v "^#.*WARN"
        done
    done
} | tee -a "$OUT"
