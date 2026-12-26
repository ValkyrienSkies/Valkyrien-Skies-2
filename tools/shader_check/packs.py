"""Patches shader packs' terrain programs the way the game does (IrisTerrainLightingShader) and links them on the real driver.

The packs' programs as Iris hands them over come from a run of autotest/keep_shaders.txt (forge/run/pack_shaders/). Prints
where each keeps its light coordinate, and whether ships' light and AO are per fragment or why not.

usage: python3 packs.py CHECKOUT [PACK...]     CHECKOUT: one with common/ compiled and forge/run/pack_shaders/ in it
Writes the patched sources to forge/run/pack_shaders_patched/ there.
"""
import concurrent.futures, glob, os, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
JDK = "/usr/lib/jvm/java-17-openjdk/bin/"
checkout = os.path.abspath(sys.argv[1])
packs = os.path.join(checkout, "forge/run/pack_shaders")
names = sys.argv[2:] or sorted(os.listdir(packs))
tmp = tempfile.mkdtemp(prefix="vs_packs_")
gl = os.path.join(tmp, "packgl")
subprocess.run(["cc", "-O1", "-o", gl, os.path.join(HERE, "packgl.c"), "-lEGL", "-lGL"], check=True)
# Not in the repository: the libraries of common's runtime classpath, colon separated, wherever this machine keeps them.
libraries = os.path.join(HERE, "../../autotest/perf/harness/classpath.txt")
if not os.path.exists(libraries): sys.exit("write common's runtime classpath to " + os.path.normpath(libraries))
libraries = open(libraries).read().strip()
built = [os.path.join(checkout, "common/build", d) for d in ("classes/java/main", "classes/kotlin/main", "resources/main")]
# The one the config's enums were compiled for, before any older one the libraries bring.
kotlin = [j for v in ("1.9.*", "2.*") for j in sorted(glob.glob(os.path.expanduser(
    "~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/" + v + "/*/kotlin-stdlib-*.jar"))) if "sources" not in j]
if not kotlin: sys.exit("no Kotlin 1.9 or later in the Gradle cache")
# Sources over the built resources, so that a shader can be changed without a build.
classpath = ":".join([os.path.join(checkout, "common/src/main/resources")] + built + kotlin[-1:] + [libraries])
subprocess.run([JDK + "javac", "-cp", classpath, "-d", tmp, os.path.join(HERE, "PackCheck.java")], check=True)
env = dict(os.environ, __EGL_VENDOR_LIBRARY_FILENAMES="/usr/share/glvnd/egl_vendor.d/10_nvidia.json", __GL_SHADER_DISK_CACHE="0")
out = os.path.join(checkout, "forge/run/pack_shaders_patched")
def check(name):
    return subprocess.run([JDK + "java", "-cp", tmp + ":" + classpath, "PackCheck", gl, out, os.path.join(packs, name)],
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env=env).stdout
with concurrent.futures.ThreadPoolExecutor(6) as pool:
    for text in pool.map(check, names): print(text, end="", flush=True)
