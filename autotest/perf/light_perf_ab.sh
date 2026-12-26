#!/usr/bin/env bash
# Frame times of autotest/light_perf_ab.txt for two checkouts, in turns, at 1920x1080 without a frame limit. Nothing else should be
# using the GPU.
#
#   light_perf_ab.sh <checkout a> <checkout b> [turns, default 2]       each a copy as queue.sh uses
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900 AUTOTEST_UNCAP_FPS=1 AUTOTEST_W=1920 AUTOTEST_H=1080
export AUTOTEST_GRADLE_ARGS="-Psodium_runtime=${RUNTIME:-legacy} -I $HERE/keep-vs-core.init.gradle"
for turn in $(seq "${3:-2}"); do
    for side in a b; do
        cd "$([ $side = a ] && echo "$1" || echo "$2")" || exit 1
        cp forge/run/options.txt /tmp/light_perf_options.$$
        sed -i "s/^fullscreen:.*/fullscreen:true/; s/^pauseOnLostFocus:.*/pauseOnLostFocus:false/" forge/run/options.txt
        echo "== $side turn $turn $(date +%T)"
        autotest/perf/run_script.sh "light_perf_${side}$turn" autotest/light_perf_ab.txt light_perf_ab < /dev/null | grep "^run:"
        cp /tmp/light_perf_options.$$ forge/run/options.txt; rm -f /tmp/light_perf_options.$$
        grep -aoE "compare [a-z]+_a[0-9]: .*" "autotest/perf/results/scripts/light_perf_${side}$turn/latest.log"
    done
done
