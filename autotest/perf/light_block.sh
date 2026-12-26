#!/usr/bin/env bash
# Run autotest/light_block.txt under one flood and keep its evidence.
#
#   autotest/perf/light_block.sh <label> <gpu|cpu> [sodium_runtime, default legacy]
#
# Evidence goes to autotest/perf/results/light_block/<label>/; the client configs the run touches are restored.
set -uo pipefail
cd "$(dirname "$0")/../.."

LABEL="${1:?label}"
FLOOD="${2:?gpu|cpu}"
RUNTIME="${3:-legacy}"
OUT="autotest/perf/results/light_block/$LABEL"
RUN=forge/run
mkdir -p "$OUT"
GPU=$([ "$FLOOD" = gpu ] && echo true || echo false)

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    [ -f "$RUN/$f" ] && cp "$RUN/$f" "$OUT/$(basename "$f").before"
done

JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900 \
    AUTOTEST_VS_CONFIG="dynamicShipToWorldLighting=true dynamicShipLighting=true gpuDynamicLightFlood=$GPU" \
    AUTOTEST_GRADLE_ARGS="-Psodium_runtime=$RUNTIME" ./autotest/run.sh autotest/light_block.txt > "$OUT/run.log" 2>&1
RUN_EXIT=$?
echo "run: exit $RUN_EXIT ($(tail -1 "$OUT/run.log"))"
cp "$RUN/logs/latest.log" "$OUT/latest.log" 2>/dev/null
cp "$RUN/screenshots/light_block.png" "$OUT/" 2>/dev/null

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    b="$OUT/$(basename "$f").before"
    [ -f "$b" ] || continue
    if ! cmp -s "$b" "$RUN/$f"; then
        echo "config: $f changed during the run; restored"
        cp "$b" "$RUN/$f"
    fi
done

python3 -I autotest/perf/light_block_check.py --log "$OUT/latest.log"
CHECK_EXIT=$?
grep -aE "\[autotest\] gl errors:" "$OUT/latest.log" | tail -1
[ "$RUN_EXIT" = 0 ] && [ "$CHECK_EXIT" = 0 ]
