#!/bin/bash
# usage: perf_ab.sh TEST SAVE "name|extra cfg" ...   (SAVE "-" for none)
S="$(cd "$(dirname "$0")" && pwd)"
cd /media/Other/Software/programming/java/Valkyrien-Skies-2
T=$1; SV=$2; shift 2
A="dynamicShipLighting=true dynamicShipBiomeTinting=true betterVanillaShipShading=true dynamicShipToWorldLighting=true shipShadows=true"
O=forge/run/options.txt; cp $O $S/options.txt.now; sed -i 's/^fullscreen:.*/fullscreen:true/; s/^pauseOnLostFocus:.*/pauseOnLostFocus:false/' $O
for spec in "$@"; do IFS='|' read name cfg <<< "$spec"
  if [ "$SV" = "-" ]; then sv=""; else sv="$SV"; fi
  SAVE="${sv:-New World (1)}" AUTOTEST_W=${W:-1920} AUTOTEST_H=${H:-1080} UNCAP=1 EXTRA_CFG="$A $cfg" $S/run_one.sh $name:false:Eclipse-Shader:$T >/dev/null 2>&1
  echo "$name: $(grep -oE '\[autotest\] fps [A-Za-z_]+: [0-9]+' $S/results/lk/$name.latest.log | awk '{print $3$4}' | sed 's/:/=/' | tr '\n' ' ') result=$(tail -1 $S/results/lk/$name.log)"
done
cp $S/options.txt.now $O; cp $S/backup/oculus.orig forge/run/config/oculus.properties
cmp $S/backup/client.toml.orig forge/run/config/valkyrienskies/valkyrienskies-client.toml && echo cfg-ok
