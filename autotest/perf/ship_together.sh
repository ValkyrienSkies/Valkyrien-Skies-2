#!/usr/bin/env bash
# autotest/ship_together.txt: ships drawn together against the same ships drawn one by one, pixel by pixel.
set -uo pipefail
cd "$(dirname "$0")/../.."
D=autotest/perf/results/scripts/ship_together
./autotest/perf/run_script.sh ship_together autotest/ship_together.txt ship_together | grep -E 'run:|gl errors'
rm -rf "$D/on" "$D/off"; mkdir -p "$D/on" "$D/off"
for w in mixed turned grown fewer far; do
    for m in on off; do cp "$D/g_${w}_$m.png" "$D/$m/$w.png"; done
done
python3 autotest/perf/shot_diff.py "$D/on" "$D/off" mixed.png turned.png grown.png fewer.png far.png
