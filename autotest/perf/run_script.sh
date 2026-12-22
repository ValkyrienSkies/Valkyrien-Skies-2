#!/usr/bin/env bash
# Run any autotest script and keep its evidence: the log and every screenshot it took.
#
#   autotest/perf/run_script.sh <label> <script> [world name]
#
# Evidence goes to autotest/perf/results/scripts/<label>/; the client configs the run touches are restored.
# AUTOTEST_VS_CONFIG, AUTOTEST_GRADLE_ARGS and VS_CORE_DIR pass through to run.sh as usual.
set -uo pipefail
cd "$(dirname "$0")/../.."
LABEL="${1:?label}"
SCRIPT="${2:?script}"
WORLD="${3:-autotest}"
OUT="autotest/perf/results/scripts/$LABEL"
RUN=forge/run
mkdir -p "$OUT"
for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    [ -f "$RUN/$f" ] && cp "$RUN/$f" "$OUT/$(basename "$f").before"
done
MARK="$OUT/.start"; touch "$MARK"
JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT="${AUTOTEST_TIMEOUT:-900}" \
    ./autotest/run.sh "$SCRIPT" "$WORLD" > "$OUT/run.log" 2>&1
echo "run: exit $? ($(tail -1 "$OUT/run.log"))"
cp "$RUN/logs/latest.log" "$OUT/latest.log" 2>/dev/null
find "$RUN/screenshots" -maxdepth 1 -name "*.png" -newer "$MARK" -exec cp {} "$OUT/" \;
rm -f "$MARK"
for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    b="$OUT/$(basename "$f").before"
    [ -f "$b" ] || continue
    cmp -s "$b" "$RUN/$f" || { echo "config: $f changed during the run; restored"; cp "$b" "$RUN/$f"; }
done
grep -aE "\[autotest\] gl errors:" "$OUT/latest.log" | tail -1 | sed 's/.*\[autotest\]/[autotest]/'
ls "$OUT"/*.png 2>/dev/null
