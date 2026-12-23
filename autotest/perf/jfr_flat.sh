#!/usr/bin/env bash
# jfr_top.py over several recordings at once, launcher frames left out.  jfr_flat.sh <under> <top> <file.jfr>...
under="$1"; top="$2"; shift 2
cd "$(dirname "$0")"
for f in "$@"; do
    python3 jfr_top.py "$f" --under "$under" --top 500 | grep -vE 'invoke|Launch|Main|GameRenderer|Minecraft\.run|RayQuery|LevelViewScopes|[0-9]+\.(run|get|call)|Launcher|Lambda|lambda|DelegatingMethod|mixinextras|Method\.|TransformerRuntime|wrapMethod' | head -"$top" > "$f.txt" &
done
wait
