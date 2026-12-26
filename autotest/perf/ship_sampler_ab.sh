#!/usr/bin/env bash
# Frame rate of autotest/hull_fill_perf.txt with ship faces read by vsf_deficitShip (as in the tree) and by
# vsf_deficitVanilla (as before it), new-old. The edited shader is put back afterwards.
set -uo pipefail
cd "$(dirname "$0")/../.."
F=common/src/main/resources/assets/valkyrienskies/shaders/chunk/ship.fsh
KEEP=autotest/perf/results/scripts/ship_sampler_ab_ship.fsh
mkdir -p "$(dirname "$KEEP")"
cp "$F" "$KEEP"
trap 'cp "$KEEP" "$F"' EXIT
export AUTOTEST_UNCAP_FPS=1
for l in new old; do
    if [ "$l" = old ]; then
        sed -i 's/vsf_deficitShip(worldPos, worldN)/vsf_deficitVanilla(worldPos, worldN)/' "$F"
        grep -q 'vsf_deficitVanilla(worldPos, worldN)' "$F" || { echo "control edit did not apply"; exit 1; }
    fi
    ./autotest/perf/run_script.sh "hull_fill_$l" autotest/hull_fill_perf.txt hull_fill_perf | grep -v png
    echo "== $l"
    grep -aoE "perf (blocked|plain): fps=[0-9]+" "autotest/perf/results/scripts/hull_fill_$l/latest.log" | tr '\n' ' '; echo
done
