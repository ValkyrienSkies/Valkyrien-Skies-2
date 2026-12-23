#!/usr/bin/env bash
# Run several autotest scripts, one after the other, in a copy of the checkout, so the checkout itself stays free to play from.
# Two copies can run at once (for checks, not for frame times). See keep-vs-core.init.gradle for why vs-core is left as it is built.
#
#   queue.sh <copy dir> <legacy|backport> < list      list lines: label script.txt world [AUTOTEST_VS_CONFIG]
S="$(cd "$(dirname "$0")/../.." && pwd)"; T="${1:?copy dir}"; RT="${2:?sodium_runtime}"
cd $T || exit 1
for m in common forge fabric; do rsync -a --delete $S/$m/src/ $T/$m/src/; done
rsync -a $S/autotest/*.txt $T/autotest/; rsync -a --exclude results --exclude backup $S/autotest/perf/ $T/autotest/perf/; mkdir -p $T/autotest/perf/results/scripts
export VS_CORE_DIR="$(cd "$S/../vs-core" && pwd)" JAVA_HOME=/usr/lib/jvm/java-17-openjdk AUTOTEST_TIMEOUT=900
export AUTOTEST_GRADLE_ARGS="-Psodium_runtime=$RT -I $S/autotest/perf/keep-vs-core.init.gradle"
while read -r label script world conf; do
  [ -z "$label" ] && continue
  echo "== $label $(date +%T)"
  if [ -n "$conf" ]; then export AUTOTEST_VS_CONFIG="$conf"; else unset AUTOTEST_VS_CONFIG; fi
  nice autotest/perf/run_script.sh $label autotest/$script $world < /dev/null | grep -v png
done
echo "queue done $(date +%T)"
