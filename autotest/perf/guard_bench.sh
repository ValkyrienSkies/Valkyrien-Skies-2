#!/usr/bin/env bash
# Run autotest/perf/harness/GuardBench.java against one vs-core checkout's built module jars.
#
#   autotest/perf/guard_bench.sh <vs-core dir>
#
# The checkout's api/util/internal/impl classes must be compiled (./gradlew :impl:classes there).
set -euo pipefail
cd "$(dirname "$0")/../.."
CORE="${1:?vs-core dir}"
JAVA_HOME=/usr/lib/jvm/java-17-openjdk
dep() { find ~/.gradle/caches/modules-2 -name "$1.jar" ! -name "*sources*" | sort -V | tail -1; }
# Each module's compiled classes, not its jars: impl's plain jar comes out of the ProGuard/shadow chain and is not
# rebuilt by :impl:jar, and build/libs keeps the jars of every version a checkout has built.
CP=""
for m in api util internal impl; do
    for d in kotlin/main java/main; do [ -d "$CORE/$m/build/classes/$d" ] && CP="$CP$CORE/$m/build/classes/$d:"; done
done
for n in "kotlin-stdlib-2*" "joml-1.10*" "log4j-api-2*" "log4j-core-2*" "jackson-annotations-2*" "jackson-databind-2*" \
    "jackson-core-2*"; do CP="$CP$(dep "$n"):"; done
OUT=$(mktemp -d)
"$JAVA_HOME/bin/javac" -proc:none -d "$OUT" -cp "$CP" autotest/perf/harness/GuardBench.java
echo "core: $(git -C "$CORE" log --oneline -1)"
"$JAVA_HOME/bin/java" -Xms1g -Xmx1g -cp "$OUT:$CP" GuardBench
rm -rf "$OUT"
