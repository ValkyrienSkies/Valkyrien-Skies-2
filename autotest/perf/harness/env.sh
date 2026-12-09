# Shared by the harness scripts: finds the Minecraft jars, compiles the mod's common module and the harness.
# Sets R (repo), B (build dir), JAVA_HOME, VANILLA, FORGE_MC, LIBS, COMMON, RUN_CP.
R="$(cd "$H/../../.." && pwd)"
B="$H/build"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}"
# Minecraft: the vanilla Mojang-mapped jar bootstraps in a plain JVM (the Forge-patched one needs FML).
VANILLA="$(find ~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged -name 'minecraft-merged-1.20.1-*.jar' ! -name '*sources*' | head -1)"
FORGE_MC="$(find "$R/.gradle/loom-cache/minecraftMaven" -name 'forge-1.20.1-*-minecraft-merged-project-*.jar' ! -name '*sources*' | head -1)"
LIBS="$(tr '\n' ':' < "$R/forge/.gradle/loom-cache/forge_minecraft_classpath.txt")"
[ -n "$VANILLA" ] && [ -n "$FORGE_MC" ] || { echo "harness: Minecraft jars not found in the Gradle caches" >&2; exit 1; }

echo "harness: compiling the mod (common)" >&2
(cd "$R" && JAVA_HOME="$JAVA_HOME" ./gradlew :common:compileJava -q --console=plain >/dev/null 2>&1) \
    || { echo "harness: :common:compileJava failed" >&2; exit 1; }
COMMON="$R/common/build/classes/java/main:$R/common/build/classes/kotlin/main"

mkdir -p "$B/harness"
# LevelAccessor stubs are generated against the jar in use, then the harness is compiled.
"$JAVA_HOME/bin/java" -cp "$VANILLA:$LIBS" "$H/tools/GenLevelStubs.java" > "$H/src/HarnessLevelStubs.java"
"$JAVA_HOME/bin/javac" -nowarn -cp "$VANILLA:$LIBS:$COMMON" -d "$B/harness" "$H/src"/*.java 2>&1 | grep -v "^Note:" || true
RUN_CP="$B/harness:$COMMON:$VANILLA:$LIBS"
