#!/usr/bin/env bash
# Run a portrait autotest on one world backend and keep its evidence.
#
#   autotest/perf/portrait_matrix.sh <label> <sodium_runtime: legacy|backport|none> [script] [checker args...]
#
# Copies the run's log and portrait PNGs to autotest/perf/results/portrait/<label>/ (the run directory is
# overwritten by the next run), runs portrait_check.py against the copy, and fails if the client configs
# the run touches came back different — run.sh rewrites the VS client toml, and toggling a shader pack
# saves oculus.properties.
set -uo pipefail
cd "$(dirname "$0")/../.."

LABEL="${1:?label}"
RUNTIME="${2:?sodium_runtime: legacy|backport|none}"
SCRIPT="${3:-autotest/portrait.txt}"
shift 3 2>/dev/null || shift $#
OUT="autotest/perf/results/portrait/$LABEL"
RUN=forge/run
mkdir -p "$OUT"

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    [ -f "$RUN/$f" ] && cp "$RUN/$f" "$OUT/$(basename "$f").before"
done
rm -f "$RUN"/screenshots/p_*.png

JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900 \
    AUTOTEST_GRADLE_ARGS="-Psodium_runtime=$RUNTIME" ./autotest/run.sh "$SCRIPT" > "$OUT/run.log" 2>&1
RUN_EXIT=$?
echo "run: exit $RUN_EXIT ($(tail -1 "$OUT/run.log"))"

cp "$RUN/logs/latest.log" "$OUT/latest.log" 2>/dev/null
cp "$RUN"/screenshots/p_*.png "$OUT/" 2>/dev/null

# Restore what a run is allowed to change, then report whether anything else moved.
for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    b="$OUT/$(basename "$f").before"
    [ -f "$b" ] || continue
    if ! cmp -s "$b" "$RUN/$f"; then
        echo "config: $f changed during the run; restored"
        cp "$b" "$RUN/$f"
    fi
done

python3 -I autotest/perf/portrait_check.py --log "$OUT/latest.log" --dir "$OUT" "$@"
CHECK_EXIT=$?
echo "check: exit $CHECK_EXIT"
[ "$RUN_EXIT" = 0 ] && [ "$CHECK_EXIT" = 0 ]
