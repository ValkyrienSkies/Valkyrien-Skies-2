#!/bin/bash
# usage: run_one.sh NAME:SHADERS:PACK:TEST ...   (env: SAVE, EXTRA_CFG, AUTOTEST_W/H, UNCAP, PAINT)
# Runs autotest/TEST.txt on a copy of SAVE with EXTRA_CFG applied to the VS client toml, keeps the log,
# latest.log and screenshot under results/lk/, and puts the client toml and oculus config back afterwards.
S="$(cd "$(dirname "$0")" && pwd)"
cd /media/Other/Software/programming/java/Valkyrien-Skies-2
P=forge/run/config/oculus.properties; C=forge/run/config/valkyrienskies/valkyrienskies-client.toml
cp $C $S/client.toml.user; sed -i "s/^debugFloodPaint = .*/debugFloodPaint = ${PAINT:-0}/" $C
for kv in $EXTRA_CFG; do k=${kv%%=*}; v=${kv#*=}; if grep -q "^$k = " $C; then sed -i "s/^$k = .*/$k = $v/" $C; else sed -i "0,/^gpuDynamicLightFlood = /s//$k = $v\ngpuDynamicLightFlood = /" $C; fi; done
run() { sed -i "s/^shaderPack=.*/shaderPack=$3/; s/^enableShaders=.*/enableShaders=$2/" $P
  rm -rf forge/run/saves/vs_leak_copy; cp -r "forge/run/saves/${SAVE:-New World (1)}" forge/run/saves/vs_leak_copy; rm -f forge/run/saves/vs_leak_copy/session.lock
  rm -f forge/run/screenshots/$4*.png; mkdir -p $S/results/lk
  AUTOTEST_W=${AUTOTEST_W:-1600} AUTOTEST_H=${AUTOTEST_H:-900} AUTOTEST_UNCAP_FPS=${UNCAP:-0} AUTOTEST_TIMEOUT=420 JAVA_HOME=/usr/lib/jvm/java-17-openjdk timeout 600 autotest/run.sh autotest/$4.txt > $S/results/lk/$1.log 2>&1
  cp forge/run/screenshots/$4*.png $S/results/lk/$1.png 2>/dev/null; cp forge/run/logs/latest.log $S/results/lk/$1.latest.log; echo "$1: $(tail -1 $S/results/lk/$1.log)"; }
for spec in "$@"; do IFS=: read name sh pack test <<< "$spec"; run $name $sh $pack $test; done
cp $S/client.toml.user $C; rm -rf forge/run/saves/vs_leak_copy
sed -i "s/^shaderPack=.*/shaderPack=Eclipse-Shader/; s/^enableShaders=.*/enableShaders=false/" $P
