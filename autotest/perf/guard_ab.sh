#!/usr/bin/env bash
# A/B of vs-core's double-transform guard: autotest/guard_perf.txt (moving jenga) against two vs-core checkouts,
# alternated A B A B ... so drift in machine load hits both sides alike.
#
#   autotest/perf/guard_ab.sh <rounds> <vs-core A dir> <vs-core B dir>
#
# Evidence goes to autotest/perf/results/guard/<A|B>-<round>/; the client configs the run touches are restored.
# Summary: autotest/perf/guard_summary.py.
set -uo pipefail
cd "$(dirname "$0")/../.."

ROUNDS="${1:?rounds}"
A="${2:?vs-core A}"
B="${3:?vs-core B}"
RUN=forge/run
BASE=autotest/perf/results/guard
mkdir -p "$BASE"
for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    [ -f "$RUN/$f" ] && cp "$RUN/$f" "$BASE/$(basename "$f").before"
done
echo "A=$A ($(git -C "$A" log --oneline -1))" > "$BASE/sides.txt"
echo "B=$B ($(git -C "$B" log --oneline -1))" >> "$BASE/sides.txt"

for round in $(seq 1 "$ROUNDS"); do
    for side in A B; do
        dir=$([ "$side" = A ] && echo "$A" || echo "$B")
        out="$BASE/$side-$round"
        mkdir -p "$out"
        VS_CORE_DIR="$dir" JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900 \
            ./autotest/run.sh autotest/guard_perf.txt guard_perf > "$out/run.log" 2>&1
        echo "$side-$round: exit $? ($(tail -1 "$out/run.log"))"
        cp "$RUN/logs/latest.log" "$out/latest.log" 2>/dev/null
        grep -a "\[autotest\] perf" "$out/latest.log" | sed 's/.*\[autotest\] //'
    done
done

for f in config/valkyrienskies/valkyrienskies-client.toml options.txt config/oculus.properties; do
    b="$BASE/$(basename "$f").before"
    [ -f "$b" ] || continue
    cmp -s "$b" "$RUN/$f" || { echo "config: $f changed during the runs; restored"; cp "$b" "$RUN/$f"; }
done
python3 -I autotest/perf/guard_summary.py "$BASE"
