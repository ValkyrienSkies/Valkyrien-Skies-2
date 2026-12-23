#!/usr/bin/env bash
# autotest/renderer_compare.txt at 1920x1080, fullscreen (the default window is 854x480 whatever the display), and at
# 854x480, where pixels count for little.
#
#   renderer_compare.sh <label> [big|small]    -> results/scripts/rc_<label>_{big,small}/, CPU profiles beside the logs
#
# SELF_AO=1 puts back the bug where a ship drawn by Sodium got its own projected AO on top (its index not passed on),
# to see what that cost. The source is restored afterwards.
set -uo pipefail
cd "$(dirname "$0")/../.."
LABEL="${1:?label}"
export AUTOTEST_UNCAP_FPS=1
if [ -n "${SELF_AO:-}" ]; then
    F=common/src/main/java/org/valkyrienskies/mod/compat/sodium/SodiumCompat.java
    KEEP=autotest/perf/results/scripts/SodiumCompat.java.keep
    cp "$F" "$KEEP"
    trap 'cp "$KEEP" "$F"' EXIT
    sed -i 's/^            ? getShipOccluderList().indexOfShip(ship.getId()) : -1);/            ? -1 : -1);/' "$F"
    cmp -s "$F" "$KEEP" && { echo "control edit did not apply"; exit 1; }
fi
OPTIONS=forge/run/options.txt
cp "$OPTIONS" autotest/perf/results/scripts/options.txt.keep
restore() {
    cp autotest/perf/results/scripts/options.txt.keep "$OPTIONS"
    [ -n "${KEEP:-}" ] && cp "$KEEP" "$F"
}
trap restore EXIT
for size in big:1920:1080:true small:854:480:false; do
    IFS=: read -r name w h full <<< "$size"
    [ -n "${2:-}" ] && [ "$2" != "$name" ] && continue
    out="autotest/perf/results/scripts/rc_${LABEL}_$name"
    rm -f forge/run/autotest-*.jfr
    sed -i "s/^fullscreen:.*/fullscreen:$full/; s/^pauseOnLostFocus:.*/pauseOnLostFocus:false/" "$OPTIONS"
    AUTOTEST_W=$w AUTOTEST_H=$h ./autotest/perf/run_script.sh "rc_${LABEL}_$name" autotest/renderer_compare.txt renderer_compare | grep -v png
    mv forge/run/autotest-*.jfr "$out/" 2>/dev/null
    echo "== $LABEL $name (${w}x$h)"
    grep -aoE "frames [a-zA-Z0-9_]+: .*" "$out/latest.log"
done
