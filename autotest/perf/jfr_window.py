#!/usr/bin/env python3
"""What one thread did in part of a recording: jfr_window.py <file.jfr> <thread name> [HH:MM:SS HH:MM:SS, in UTC] [lines].

Samples in class loading are left out and counted, as a packaged game does not remap its classes while it runs."""
import collections, re, subprocess, sys
path, thread = sys.argv[1:3]
start, end = (sys.argv[3], sys.argv[4]) if len(sys.argv) > 4 else ("00:00:00", "24:00:00")
lines = int(sys.argv[5]) if len(sys.argv) > 5 else 45
text = subprocess.run(["/usr/lib/jvm/java-17-openjdk/bin/jfr", "print", "--stack-depth", "250", "--events",
                       "jdk.ExecutionSample,jdk.NativeMethodSample", path], capture_output=True, text=True, check=True).stdout
inclusive, own, kinds, loading, total = collections.Counter(), collections.Counter(), collections.Counter(), 0, 0
for event in re.split(r"\n(?=jdk\.)", text):
    who = re.search(r'sampledThread = "([^"]+)"', event)
    when = re.search(r"startTime = (\d\d:\d\d:\d\d)", event)
    if not who or thread not in who[1] or not start <= when[1] < end or "stackTrace = [" not in event:
        continue
    total += 1
    stack = [".".join(re.sub(r"\(.*", "", line.strip()).split(".")[-2:])
             for line in event.split("stackTrace = [")[1].split("\n")[1:] if "(" in line]
    if any("ClassLoader.loadClass" in frame for frame in stack):
        loading += 1
        continue
    kinds[event.split(" ")[0].strip()] += 1
    inclusive.update(set(stack))
    own[stack[0]] += 1
print(f"{total} samples, {loading} of them loading classes; of the rest {dict(kinds)}, in percent:")
rest = max(1, total - loading)
for title, counts, count in (("inclusive", inclusive, lines), ("self", own, 14)):
    print(title)
    for frame, n in counts.most_common(count):
        print(f"  {100 * n / rest:5.1f} {frame[:110]}")
