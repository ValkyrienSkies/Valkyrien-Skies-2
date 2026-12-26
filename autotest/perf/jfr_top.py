#!/usr/bin/env python3
"""Where a thread's CPU samples go in a JFR recording.

  jfr_top.py <file.jfr> [--thread "Render thread"] [--under text] [--depth N] [--by leaf|incl] [--top 25]

incl counts a sample once for every VS method on its stack, leaf for the top frame only. --under keeps samples whose
stack has a frame containing the text.
"""
import argparse, collections, json, subprocess
ap = argparse.ArgumentParser()
ap.add_argument("file"); ap.add_argument("--thread", default="Render thread"); ap.add_argument("--under", default="")
ap.add_argument("--by", default="incl"); ap.add_argument("--top", type=int, default=25); ap.add_argument("--match", default="")
ap.add_argument("--cpu-ms", type=float, default=0.0, help="the segment's cpu ms per frame: shares are then also given in ms")
a = ap.parse_args()
raw = subprocess.run(["/usr/lib/jvm/java-17-openjdk/bin/jfr", "print", "--json", "--stack-depth", "64", "--events",
                      "jdk.ExecutionSample,jdk.NativeMethodSample", a.file], capture_output=True, text=True, check=True).stdout
total, kept, counts = 0, 0, collections.Counter()
for e in json.loads(raw)["recording"]["events"]:
    v = e["values"]
    if (v.get("sampledThread") or {}).get("javaName") != a.thread or not v.get("stackTrace"): continue
    frames = [f["method"]["type"]["name"].replace("/", ".").split(".")[-1] + "." + f["method"]["name"] for f in v["stackTrace"]["frames"]]
    total += 1
    if a.under and not any(a.under in f for f in frames): continue
    kept += 1
    for f in ({frames[0]} if a.by == "leaf" else set(frames)):
        if a.match in f: counts[f] += 1
print(f"{a.file.split('/')[-1]}: {total} samples, {kept} kept")
for name, n in counts.most_common(a.top):
    ms = f"{a.cpu_ms * n / total:6.3f} ms" if a.cpu_ms else ""
    print(f"  {100 * n / total:5.1f}% {ms}  {name}")
