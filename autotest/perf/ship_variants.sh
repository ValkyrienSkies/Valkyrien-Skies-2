#!/usr/bin/env bash
# autotest/ship_variants_small.txt and _large.txt (written by gen_ship_variants.py) at 1920x1080 fullscreen, as a table:
# 10th percentile and median frame ms per variant (see the compare verb in VsAutoTestHarness).
#
#   ship_variants.sh <label> [small|large]
set -uo pipefail
cd "$(dirname "$0")/../.."
LABEL="${1:?label}"
OPTIONS=forge/run/options.txt
KEEP=autotest/perf/results/scripts/options.txt.keep
cp "$OPTIONS" "$KEEP"
trap 'cp "$KEEP" "$OPTIONS"' EXIT
sed -i "s/^fullscreen:.*/fullscreen:true/; s/^pauseOnLostFocus:.*/pauseOnLostFocus:false/" "$OPTIONS"
for scene in ${2:-small large}; do
    AUTOTEST_UNCAP_FPS=1 AUTOTEST_W=1920 AUTOTEST_H=1080 AUTOTEST_TIMEOUT=600 \
        ./autotest/perf/run_script.sh "${LABEL}_$scene" "autotest/ship_variants_$scene.txt" ship_variants | grep -E 'run:|gl errors'
mv forge/run/autotest-*.jfr "autotest/perf/results/scripts/${LABEL}_$scene/" 2>/dev/null
echo "$scene: 10th percentile (median), ms"
grep -aoE "compare [a-z]+_[a-zA-Z0-9]+: .*" "autotest/perf/results/scripts/${LABEL}_$scene/latest.log" | python3 -c '
import re,sys
turns={}
for l in sys.stdin:
    n,f,f5,c,c5,g,g5=re.match(r"compare (\S+): frame=(.*)/(.*) cpu=(.*)/(.*) gpu=(.*)/(.*) n=",l).groups()
    m=re.match(r"(.*_(?:batched|together|solo))\d$",n)
    if m: turns.setdefault(m[1],[]).append((float(f),float(c),float(g)))
    print(f"  {n:24} frame {f} ({f5})  cpu {c} ({c5})  gpu {g} ({g5})")
med=lambda v: sorted(v)[len(v)//2]
for n,r in turns.items():
    if len(r)>2: print(f"  == {n:20} median of {len(r)} turns: frame {med([x[0] for x in r]):.3f}  cpu {med([x[1] for x in r]):.3f}  gpu {med([x[2] for x in r]):.3f}   best {min(x[0] for x in r):.3f}")'
done
