#!/usr/bin/env python3
"""Find frame stalls in a JFR recording of the client and say what the render thread was doing.

usage: autotest/perf/jfr_stall.py <recording.jfr> [latest.log]

A stall shows up as the render thread sampled in the same place for a long stretch: JFR samples running
Java code (jdk.ExecutionSample) and threads sitting in native code such as the GL driver
(jdk.NativeMethodSample), so between them a stuck render thread is seen wherever it is stuck. Prints:
  - the longest stretches where consecutive render-thread samples share their top frames,
  - GC pauses and safepoints over 20 ms,
  - the render thread's hottest frames inside the worst stretch, and its full stack there.
With latest.log, the autotest fps samples are put on the same clock.
"""
import json, subprocess, sys, re, collections, datetime

JFR = "/usr/lib/jvm/java-17-openjdk/bin/jfr"
rec = sys.argv[1]
log = sys.argv[2] if len(sys.argv) > 2 else None


def events(kinds):
    out = subprocess.run([JFR, "print", "--json", "--stack-depth", "64", "--events", ",".join(kinds), rec],
                         capture_output=True, text=True, check=True).stdout
    return json.loads(out)["recording"]["events"]


def ts(e):
    s = e["values"]["startTime"]  # e.g. 2026-11-27T18:03:01.123456789+11:00
    m = re.match(r"(.*T\d\d:\d\d:\d\d)(\.\d+)?(.*)", s)
    frac = float(m.group(2) or 0)
    base = datetime.datetime.fromisoformat(m.group(1) + m.group(3))
    return base.timestamp() + frac


def frames(e):
    st = e["values"].get("stackTrace")
    if not st:
        return []
    out = []
    for f in st["frames"]:
        m = f["method"]
        out.append(m["type"]["name"].split(".")[-1] + "." + m["name"])
    return out


def ms(d):
    # JFR durations print as ISO-8601 (PT0.0123S) in JSON.
    m = re.match(r"PT(?:(\d+)M)?([\d.]+)S", d or "PT0S")
    return (int(m.group(1) or 0) * 60 + float(m.group(2))) * 1000 if m else 0.0


samples = []
for e in events(["jdk.ExecutionSample", "jdk.NativeMethodSample"]):
    v = e["values"]
    thread = (v.get("sampledThread") or {}).get("javaName") or ""
    if thread != "Render thread":
        continue
    samples.append((ts(e), e["type"] == "jdk.NativeMethodSample", frames(e)))
samples.sort()
if not samples:
    sys.exit("no render-thread samples")
t0 = samples[0][0]
print(f"{len(samples)} render-thread samples over {samples[-1][0] - t0:.1f} s")

# Stretches of consecutive samples whose top 6 frames are identical.
def key(fr):
    return tuple(fr[:6])

runs = []
start = 0
for i in range(1, len(samples) + 1):
    if i == len(samples) or key(samples[i][2]) != key(samples[start][2]):
        dur = samples[i - 1][0] - samples[start][0]
        runs.append((dur, start, i - 1))
        start = i
runs.sort(reverse=True)
print("\nLongest stretches with the render thread in one place (top 6 frames unchanged):")
for dur, a, b in runs[:8]:
    fr = samples[a][2]
    print(f"  {dur * 1000:7.0f} ms  t={samples[a][0] - t0:6.2f}..{samples[b][0] - t0:6.2f} s  "
          f"{'native' if samples[a][1] else 'java  '}  {' < '.join(fr[:4])}")

print("\nGC pauses and safepoints over 20 ms:")
pauses = []
for e in events(["jdk.GCPhasePause", "jdk.SafepointBegin", "jdk.GarbageCollection"]):
    d = ms(e["values"].get("duration"))
    if d > 20:
        pauses.append((ts(e) - t0, d, e["type"], e["values"].get("name") or e["values"].get("gcId") or ""))
for p in sorted(pauses):
    print(f"  t={p[0]:6.2f} s  {p[1]:7.1f} ms  {p[2]}  {p[3]}")
if not pauses:
    print("  none")

# Eden at each young GC: the bytes a pause has to walk before it can resume the world. G1 sizes eden
# against -XX:MaxGCPauseMillis, so this is the column that moves when the target changes, and it is what
# says whether a pause was long because the young generation grew or because something else stalled.
eden = {}
for e in events(["jdk.G1HeapSummary"]):
    v = e["values"]
    if v.get("when") == "Before GC" and v.get("edenUsedSize"):
        eden[v.get("gcId")] = v["edenUsedSize"] / 1e6
if eden:
    worst = max(pauses, key=lambda p: p[1], default=None)
    print("\nEden walked by each young GC (MB), worst pause's gcId marked:")
    for gc_id, mb in sorted(eden.items()):
        mark = "  <-- worst" if worst and str(worst[3]) == str(gc_id) else ""
        print(f"  gcId {gc_id}: {mb:7.0f} MB{mark}")

if log:
    print("\nautotest fps samples on the recording's clock:")
    for line in open(log, errors="replace"):
        m = re.match(r"\[(\d+)(\w+)(\d{4}) (\d\d:\d\d:\d\d\.\d+)\].*\[autotest\] fps fps: (\d+)", line)
        if not m:
            continue
        day, mon, year, clock, fps = m.groups()
        when = datetime.datetime.strptime(f"{day} {mon} {year} {clock}", "%d %b %Y %H:%M:%S.%f").timestamp()
        if when - t0 > -2:
            print(f"  t={when - t0:6.2f} s  fps={fps}  (covers the second before)")

dur, a, b = runs[0]
print(f"\nRender thread during the longest stretch ({dur * 1000:.0f} ms), hottest frames:")
count = collections.Counter()
for s in samples[a:b + 1]:
    for f in set(s[2][:25]):
        count[f] += 1
for f, n in count.most_common(15):
    print(f"  {n:4d}  {f}")
print("\nFull stack at its start:")
for f in samples[a][2][:40]:
    print("   ", f)
