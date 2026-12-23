#!/usr/bin/env bash
# Run autotest/shade.txt with one betterVanillaShipShading setting and keep its evidence.
#
#   autotest/perf/shade.sh <label> <true|false> [sodium_runtime, default legacy]
#
# Evidence goes to autotest/perf/results/shade/<label>/; the client configs the run touches are restored.
set -uo pipefail
cd "$(dirname "$0")/../.."

LABEL="${1:?label}"
SHADE="${2:?betterVanillaShipShading: true|false}"
RUNTIME="${3:-legacy}"
OUT="autotest/perf/results/shade/$LABEL"
RUN=forge/run
mkdir -p "$OUT"

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    [ -f "$RUN/$f" ] && cp "$RUN/$f" "$OUT/$(basename "$f").before"
done
rm -f "$RUN"/screenshots/s_*.png

JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900 \
    AUTOTEST_VS_CONFIG="dynamicShipToWorldLighting=true dynamicShipLighting=true gpuDynamicLightFlood=true betterVanillaShipShading=$SHADE" \
    AUTOTEST_GRADLE_ARGS="-Psodium_runtime=$RUNTIME" ./autotest/run.sh autotest/shade.txt shade_test > "$OUT/run.log" 2>&1
RUN_EXIT=$?
echo "run: exit $RUN_EXIT ($(tail -1 "$OUT/run.log"))"
cp "$RUN/logs/latest.log" "$OUT/latest.log" 2>/dev/null
cp "$RUN"/screenshots/s_*.png "$OUT/" 2>/dev/null

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    b="$OUT/$(basename "$f").before"
    [ -f "$b" ] || continue
    if ! cmp -s "$b" "$RUN/$f"; then
        echo "config: $f changed during the run; restored"
        cp "$b" "$RUN/$f"
    fi
done

python3 -I autotest/perf/shade_check.py --log "$OUT/latest.log" --dir "$OUT"
CHECK_EXIT=$?
[ "$RUN_EXIT" = 0 ] && [ "$CHECK_EXIT" = 0 ]
