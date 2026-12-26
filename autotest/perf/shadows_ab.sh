#!/usr/bin/env bash
# autotest/ship_shadows.txt on the working tree, then on a control: the flood's sky mask not written and
# ship_shadows.glsl (and its minecraft copy) as committed. The edited sources are put back afterwards.
set -uo pipefail
cd "$(dirname "$0")/../.."
A=common/src/main/resources/assets
FILES=("$A/valkyrienskies/shaders/compute/vs_light_stamp.comp" "$A/valkyrienskies/shaders/include/ship_shadows.glsl"
    "$A/minecraft/shaders/include/vs_ship_shadows.glsl")
KEEP=autotest/perf/results/scripts/shadows_ab_sources
mkdir -p "$KEEP"
for f in "${FILES[@]}"; do cp "$f" "$KEEP/"; done
restore() { for f in "${FILES[@]}"; do cp "$KEEP/$(basename "$f")" "$f"; done; }
trap restore EXIT
export AUTOTEST_UNCAP_FPS=1
./autotest/perf/run_script.sh shadows_new autotest/ship_shadows.txt ship_shadows | grep -v png
sed -i 's/^        vs_writeSkyMask(centre);$/        \/\/ control/' "${FILES[0]}"
grep -q "// control" "${FILES[0]}" || { echo "control edit did not apply"; exit 1; }
for f in "${FILES[@]:1}"; do git show "HEAD:$f" > "$f"; done
./autotest/perf/run_script.sh shadows_control autotest/ship_shadows.txt ship_shadows | grep -v png
for l in shadows_new shadows_control; do
    echo "== $l"
    grep -aoE "perf sky_(on|off): fps=[0-9]+" "autotest/perf/results/scripts/$l/latest.log" | sort | uniq -c
    python3 autotest/perf/shadow_grid_check.py --dir "autotest/perf/results/scripts/$l"
done
