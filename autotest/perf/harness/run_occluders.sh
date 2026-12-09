#!/usr/bin/env bash
# Offline timing of VsShipOccluderList's per-frame directory + crowd-grid build while the jenga tower scatters:
# the baseline copy in baseline/ against the working tree, with a per-frame checksum of everything written so a
# change can be shown to produce identical bytes. No game client and no GPU.
#
#   usage: autotest/perf/harness/run_occluders.sh [speeds b/s...]     (default: 0 2 8 16)
#
# Results are appended to autotest/perf/results/occluder_grid.txt.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
source "$H/env.sh"
SPEEDS=("$@"); [ $# -eq 0 ] && SPEEDS=(0 2 8 16)
OUT="$R/autotest/perf/results/occluder_grid.txt"

rm -rf "$B/occ-old"; mkdir -p "$B/occ-old"
"$JAVA_HOME/bin/javac" -nowarn -cp "$FORGE_MC:$LIBS:$COMMON" -d "$B/occ-old" "$H/baseline/VsShipOccluderList.java" 2>&1 | grep -v "^Note:" || true

{
    echo "== $(date '+%F %T')  baseline/VsShipOccluderList.java vs working tree"
    for s in "${SPEEDS[@]}"; do
        "$JAVA_HOME/bin/java" -cp "$B/occ-old:$RUN_CP" OccluderGridHarness baseline "$s" "$B/occ-baseline-$s.crc" 2>&1 | grep -E "^baseline|Exception|at "
        "$JAVA_HOME/bin/java" -cp "$RUN_CP" OccluderGridHarness current "$s" "$B/occ-current-$s.crc" 2>&1 | grep -E "^current|Exception|at "
        if cmp -s "$B/occ-baseline-$s.crc" "$B/occ-current-$s.crc"; then
            echo "  speed $s: identical output on every frame"
        else
            echo "  speed $s: OUTPUT DIFFERS, first at frame $(cmp "$B/occ-baseline-$s.crc" "$B/occ-current-$s.crc" | head -1)"
        fi
    done
} | tee -a "$OUT"
