#!/bin/bash
# VANILLA vs BATCHED with ship AO cut back three ways; results in results/ao_off.txt.
S="$(cd "$(dirname "$0")" && pwd)"
cd $S
B='defaultRenderer="BATCHED"'; NL='dynamicShipToWorldLighting=false'
./perf_ab.sh jenga_perf - "p_van|" "p_van_mergeoff|shipAoMerging=\"OFF\"" "p_van_vertex|shipAoPixelDistance=0.0" "p_van_nolight|$NL" "p_bat|$B" "p_bat_nolight|$B $NL" > $S/results/ao_off.txt 2>&1
./perf_ab.sh jenga_move - "q_van|" "q_van_mergeoff|shipAoMerging=\"OFF\"" "q_van_vertex|shipAoPixelDistance=0.0" "q_van_nolight|$NL" "q_bat|$B" >> $S/results/ao_off.txt 2>&1
[ -f "$S/results/lk/p_van.latest.log" ] && grep -q "fps JENGA" "$S/results/lk/p_van.latest.log" || ./perf_ab.sh jenga_perf - "p_van|" >> $S/results/ao_off.txt 2>&1
cmp $S/backup/options.txt.orig /media/Other/Software/programming/java/Valkyrien-Skies-2/forge/run/options.txt && echo options-ok >> $S/results/ao_off.txt
echo CHAIN-DONE >> $S/results/ao_off.txt
