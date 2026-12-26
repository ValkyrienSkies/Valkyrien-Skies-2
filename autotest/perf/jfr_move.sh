#!/usr/bin/env bash
# JFR capture of autotest/jenga_move.txt from the moment the pieces are released, covering the one-off
# frame stall about 10 s later. VANILLA renderer, default ship AO, 1920x1080 (perf_ab.sh's settings).
#
#   usage: autotest/perf/jfr_move.sh [name=jfr_move] [extra cfg...]   -> results/jfr/<name>.jfr
set -euo pipefail
S="$(cd "$(dirname "$0")" && pwd)"
R="$(cd "$S/../.." && pwd)"
NAME="${1:-jfr_move}"; shift || true
JDK=/usr/lib/jvm/java-17-openjdk
OUT="$S/results/jfr/$NAME.jfr"
mkdir -p "$S/results/jfr"; rm -f "$OUT"
LOG="$R/forge/run/logs/latest.log"
# Only this run's client: autotest/run.sh's -Dvs.autotest=<script>.
PATTERN="-Dvs.autotest=$R/autotest/jenga_move.txt( |\$)"

rm -f "$LOG"
(
    for _ in $(seq 1 600); do
        if grep -qa "cmd vs set-static @v false" "$LOG" 2>/dev/null; then
            PID="$(pgrep -f -- "$PATTERN" | head -1)"
            [ -n "$PID" ] || { echo "jfr: client not found" >&2; exit 1; }
            "$JDK/bin/jcmd" "$PID" JFR.start name=vsmove duration=16s settings=profile filename="$OUT" >/dev/null
            echo "jfr: recording pid $PID -> $OUT"
            exit 0
        fi
        sleep 0.5
    done
    echo "jfr: release never logged" >&2; exit 1
) &
WATCH=$!
"$S/perf_ab.sh" jenga_move - "$NAME|$*"
wait "$WATCH"
ls -la "$OUT"
