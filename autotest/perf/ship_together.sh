#!/usr/bin/env bash
# autotest/ship_together.txt: ships drawn together against the same ships drawn one by one, pixel by pixel.
set -uo pipefail
cd "$(dirname "$0")/../.."
D=autotest/perf/results/scripts/ship_together
OPTIONS=forge/run/options.txt
cp "$OPTIONS" "$OPTIONS.keep"
trap 'mv "$OPTIONS.keep" "$OPTIONS"' EXIT
# They move between two shots.
sed -i 's/^renderClouds:.*/renderClouds:"false"/' "$OPTIONS"
./autotest/perf/run_script.sh ship_together autotest/ship_together.txt ship_together | grep -E 'run:|gl errors'
python3 autotest/perf/shot_diff.py "$D" mixed turned grown fewer far
