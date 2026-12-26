#!/bin/bash
# Builds the static ship-AO harness: the C/EGL renderer and the Java driver around the real VsShipOccluderList.
set -e
cd "$(dirname "$0")"
REPO=$(git rev-parse --show-toplevel)
gcc -O2 -o aor aor.c -lEGL -lGL
c() { find ~/.gradle/caches "$@" -not -name "*sources*" -not -name "*javadoc*" 2>/dev/null | head -1; }
CP=$(ls "$REPO"/.gradle/loom-cache/minecraftMaven/net/minecraft/minecraft-merged-project-@common/*/*.jar | head -1)
for n in lwjgl-3.3.1.jar lwjgl-3.3.1-natives-linux.jar lwjgl-opengl-3.3.1.jar "fastutil-8.5*.jar" joml-1.10.5.jar \
         joml-primitives-1.10.0.jar "datafixerupper-6*.jar" "guava-3*.jar" "failureaccess-1*.jar" "slf4j-api-2*.jar" \
         "logging-1*.jar" "commons-lang3-3*.jar"; do CP="$CP:$(c -name "$n")"; done
CP="$CP:$(ls ~/.m2/repository/org/valkyrienskies/core/api/*/api-*[0-9a-f].jar | head -1)"
# What those two use of the rest of the mod, as Gradle last compiled it.
CP="$CP:$REPO/common/build/classes/java/main"
echo "CP=\"$CP\"" > java/cp.env
mkdir -p java/cls
/usr/lib/jvm/java-17-openjdk/bin/javac -encoding UTF-8 -proc:none -nowarn -d java/cls -cp "$CP" \
  "$REPO"/common/src/main/java/org/valkyrienskies/mod/compat/sodium/shader/VsShipOccluderList.java \
  "$REPO"/common/src/main/java/org/valkyrienskies/mod/compat/sodium/shader/VsShipAoLod.java java/OccDump.java
echo built
