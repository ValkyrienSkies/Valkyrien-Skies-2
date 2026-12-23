"""Builds every VS chunk program the way the game does and compiles + links each on the real GPU driver.

Sources are assembled as the game does: the mod's own VsShaderSource (compiled from the repo) inlines the VS
imports and settles the generation conditionals, then, like Sodium's ShaderParser, #import <sodium:...> comes from
the Sodium/Embeddium jar of that generation and the program's defines go in after #version. Each
generation is checked across the VS feature define sets its SodiumCompat can produce.

usage: python3 check.py [-k SUBSTRING] [--dump DIR]
    -k      only programs whose name contains SUBSTRING
    --dump  write every assembled source to DIR as well
"""
import concurrent.futures, glob, itertools, os, re, subprocess, sys, tempfile, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
VS_SHADERS = os.path.join(REPO, "common/src/main/resources/assets/valkyrienskies/shaders")

def find_jar(pattern):
    hits = sorted(glob.glob(os.path.expanduser("~/.gradle/caches/modules-2/files-2.1/" + pattern))
                  + glob.glob(os.path.join(REPO, ".gradle/loom-cache/remapped_mods/*/" + pattern)))
    if not hits:
        sys.exit(f"no jar matches {pattern}; run a Gradle build once so it is downloaded")
    return hits[0]

# Each generation: its Sodium jar, how the program's two stages are found, and the defines Sodium itself adds.
GENERATIONS = {
    "embeddium": dict(jar="maven.modrinth/embeddium/*/*/embeddium-*.jar",
                      base=["USE_FOG", "USE_FRAGMENT_DISCARD", "USE_VERTEX_COMPRESSION",
                            "VERT_POS_SCALE=(32.0/65536.0)", "VERT_POS_OFFSET=(-8.0)", "VERT_TEX_SCALE=(1.0/32768.0)"],
                      extra=[]),
    "sodium05": dict(jar="maven.modrinth/sodium/mc1.20.1-0.5.13-fabric/*/sodium-*.jar",
                     base=["USE_FOG", "USE_FRAGMENT_DISCARD", "USE_VERTEX_COMPRESSION"], extra=[]),
    "sodium09": dict(jar="net/caffeinemc/sodium-forge/*/sodium-forge-*.jar",
                     base=["USE_FOG", "USE_FRAGMENT_DISCARD", "USE_VERTEX_COMPRESSION"], extra=[]),
}

# The VsShaderSource generation each Sodium is loaded as (Embeddium tells itself apart inside the shader).
SOURCE_GENERATION = {"embeddium": "VS_SODIUM_05", "sodium05": "VS_SODIUM_05", "sodium09": "VS_SODIUM_09"}
STAGES = ["chunk/ship.vsh", "chunk/ship.fsh", "chunk/world.vsh", "chunk/world.fsh"]

def vs_sources(tmp):
    """{(generation, path): source} for every stage, through the mod's own VsShaderSource."""
    cls = os.path.join(tmp, "cls")
    javac = "/usr/lib/jvm/java-17-openjdk/bin/javac"
    subprocess.run([javac, "-d", cls, os.path.join(REPO, "common/src/main/java/org/valkyrienskies/mod/compat/sodium/shader/VsShaderSource.java"),
                    os.path.join(HERE, "VsShaderDump.java")], check=True)
    out = {}
    for generation in sorted(set(SOURCE_GENERATION.values())):
        subprocess.run(["/usr/lib/jvm/java-17-openjdk/bin/java", "-cp", cls + ":" + os.path.join(REPO, "common/src/main/resources"),
                        "VsShaderDump", os.path.join(tmp, "src"), generation] + STAGES, check=True)
        for path in STAGES:
            out[(generation, path)] = open(os.path.join(tmp, "src", generation, path)).read()
        out[(generation, "materials")] = open(os.path.join(tmp, "src", generation, "chunk/ship.fsh.materials")).read()
    return out

_jar_cache = {}
def sodium_include(gen, path):
    key = (gen, path)
    if key not in _jar_cache:
        with zipfile.ZipFile(find_jar(GENERATIONS[gen]["jar"])) as z:
            _jar_cache[key] = z.read("assets/sodium/shaders/" + path).decode()
    return _jar_cache[key]

IMPORT = re.compile(r"^\s*#import\s+<(\w+):([^>]+)>\s*$", re.M)

def resolve(gen, text):
    def sub(m):
        ns, path = m.group(1), m.group(2)
        if ns == "sodium":
            return resolve(gen, sodium_include(gen, path))
        raise ValueError("import VsShaderSource left behind: " + m.group(0))
    return IMPORT.sub(sub, text)

def assemble(gen, source, defines):
    src = resolve(gen, source)
    lines = src.split("\n")
    i = next(k for k, l in enumerate(lines) if l.strip().startswith("#version"))
    defs = [f"#define {d.split('=', 1)[0]} {d.split('=', 1)[1]}" if "=" in d else f"#define {d}" for d in defines]
    if "VS_SHIP_INDIRECT" in defines:
        # As VsShaderSource.indirect.
        lines[i] = "#version 430 core\n#extension GL_ARB_shader_draw_parameters : require"
    return "\n".join(lines[:i + 1] + defs + lines[i + 1:])

AO_VARIANTS = [[], ["VS_AO_MERGE_FAST"], ["VS_NO_AO_MERGE"]]
LOD_VARIANTS = [[], ["VS_AO_LOD_DITHER"]]

def feature_sets(gen, role):
    """Every define set SodiumCompat can build for this program (debug paints only with the flood they need)."""
    sets = []
    if role == "ship":
        for light, biome, shade, sos in itertools.product([0, 1], repeat=4):
            for flood in ([0, 1] if sos else [0]):
                f = [n for n, on in (("VS_DYNAMIC_LIGHT", light), ("VS_DYNAMIC_BIOME", biome),
                                     ("VS_DYNAMIC_SHADE", shade), ("VS_SHIP_ON_SHIP", sos), ("VS_FLOOD_GRID", flood)) if on]
                sets.append(f)
        sets += [["VS_DYNAMIC_LIGHT", "VS_DEBUG_SHIP_LIGHT=3"], ["VS_SHIP_ON_SHIP", "VS_FLOOD_GRID", "VS_DEBUG_SHIP_LIGHT=4"]]
        if gen == "sodium09":
            sets += [["VS_SHIP_ON_SHIP", "VS_FLOOD_GRID", "VS_DEBUG_FLOOD=1"], ["VS_SHIP_ON_SHIP", "VS_FLOOD_GRID", "VS_DEBUG_FLOOD=2"]]
    else:
        sets = [[], ["VS_FLOOD_GRID"], ["VS_FLOOD_GRID", "VS_DEBUG_FLOOD=1"], ["VS_FLOOD_GRID", "VS_DEBUG_FLOOD=2"],
                ["VS_FLOOD_GRID", "VS_DEBUG_SHIP_LIGHT=3"]]
    # The shadow map, on the fullest set and without the flood, whose sky light replaces it.
    if gen != "sodium09":
        sets += [max(sets, key=len) + ["VS_SHIP_SHADOW_MAP"], (["VS_SHIP_ON_SHIP"] if role == "ship" else []) + ["VS_SHIP_SHADOW_MAP"]]
    # The AO variants on the program with every other feature on (they only touch ship AO); every other set with
    # the default AO.
    out = [list(f) for f in sets]
    full = max(sets, key=len)
    for ao in AO_VARIANTS:
        for lod in LOD_VARIANTS:
            if ao or lod:
                out.append(full + ao + lod)
    return out

# Ships with materials, pieces of split ships and overlay masks, alone and all at once.
IMAGES = [["VS_MATERIAL_TERRAIN"], ["VS_NATIVE_PIECE"], ["VS_TERRAIN_MASK"],
          ["VS_NATIVE_PIECE", "VS_TERRAIN_MASK", "VS_MATERIAL_TERRAIN"]]

def image_programs(sources, gen):
    vsh = sources[(SOURCE_GENERATION[gen], "chunk/ship.vsh")]
    everything = ["VS_DYNAMIC_LIGHT", "VS_DYNAMIC_BIOME", "VS_DYNAMIC_SHADE", "VS_SHIP_ON_SHIP", "VS_FLOOD_GRID"]
    for lit in (everything, everything[:-1], ["VS_DYNAMIC_SHADE"], ["VS_DYNAMIC_LIGHT"], ["VS_NATIVE_SHIP_COLOR"],
                ["VS_NATIVE_SHIP_COLOR", "USE_VANILLA_COLOR_FORMAT"]):
        # A 0.5 thing: 0.9 has only the one colour format.
        if gen == "sodium09" and "USE_VANILLA_COLOR_FORMAT" in lit: continue
        for image in IMAGES:
            fsh = sources[(SOURCE_GENERATION[gen], "materials" if "VS_MATERIAL_TERRAIN" in image else "chunk/ship.fsh")]
            defines = lit + image
            yield f"{gen}/ship[{' '.join(defines)}]", gen, vsh, fsh, GENERATIONS[gen]["base"] + defines

def programs(sources):
    for gen in GENERATIONS:
        yield from image_programs(sources, gen)
    for gen in GENERATIONS:
        for role in ("ship", "world"):
            vsh = sources[(SOURCE_GENERATION[gen], f"chunk/{role}.vsh")]
            fsh = sources[(SOURCE_GENERATION[gen], f"chunk/{role}.fsh")]
            for defines in feature_sets(gen, role):
                yield f"{gen}/{role}[{' '.join(defines)}]", gen, vsh, fsh, GENERATIONS[gen]["base"] + defines
                # Ships drawn many at once (ShipIndirectDraw).
                if role == "ship" and any(d in defines for d in (
                        "VS_DYNAMIC_LIGHT", "VS_DYNAMIC_SHADE", "VS_DYNAMIC_BIOME", "VS_SHIP_ON_SHIP")):
                    together = defines + ["VS_SHIP_INDIRECT"]
                    yield f"{gen}/{role}[{' '.join(together)}]", gen, vsh, fsh, GENERATIONS[gen]["base"] + together
                    if "VS_SHIP_ON_SHIP" in defines:
                        together = together + ["VS_NO_SHIP_AO"]
                        yield f"{gen}/{role}[{' '.join(together)}]", gen, vsh, fsh, GENERATIONS[gen]["base"] + together

def main():
    args = sys.argv[1:]
    only = args[args.index("-k") + 1] if "-k" in args else ""
    dump = args[args.index("--dump") + 1] if "--dump" in args else None
    env = dict(os.environ, __EGL_VENDOR_LIBRARY_FILENAMES="/usr/share/glvnd/egl_vendor.d/10_nvidia.json")
    tmp = tempfile.mkdtemp(prefix="vs_shader_check_")
    sources = vs_sources(tmp)
    pairs, names = [], {}
    for n, (name, gen, vsh, fsh, defines) in enumerate(p for p in programs(sources) if only in p[0]):
        v, f = os.path.join(tmp, f"{n}.vert"), os.path.join(tmp, f"{n}.frag")
        open(v, "w").write(assemble(gen, vsh, defines)); open(f, "w").write(assemble(gen, fsh, defines))
        if dump:
            os.makedirs(dump, exist_ok=True)
            safe = re.sub(r"[^\w.-]+", "_", name)
            open(os.path.join(dump, safe + ".vert"), "w").write(open(v).read())
            open(os.path.join(dump, safe + ".frag"), "w").write(open(f).read())
        pairs += [v, f]; names[v] = name
    # Linking is nearly all of the time and each program is independent, so share them between processes.
    jobs = min(max(8, (os.cpu_count() or 1) * 2 // 3), os.cpu_count() or 1, max(1, len(names)))
    shards = [sum((pairs[i:i + 2] for i in range(2 * j, len(pairs), 2 * jobs)), []) for j in range(jobs)]
    procs = [subprocess.Popen([os.path.join(HERE, "linkcheck")] + shard, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, text=True, env=env) for shard in shards]
    with concurrent.futures.ThreadPoolExecutor(jobs) as pool:
        outs = list(pool.map(lambda p: p.communicate(), procs))
    stderr = "".join(err for _, err in outs)
    blocks = [b for out, _ in outs if out.strip() for b in re.split(r"\n(?=ok |/)", out.strip())]
    if len(blocks) != len(names):
        print(f"FAIL {len(names)} programs given to linkcheck, {len(blocks)} reported"); sys.exit(1)
    failed = 0
    for block in blocks:
        first = block.split("\n", 1)[0]
        path = first.split()[1] if first.startswith("ok ") else first.split(":")[0].split(" + ")[0]
        if not first.startswith("ok "):
            failed += 1
            print("FAIL", names.get(path, path)); print("   " + block.replace("\n", "\n   ")[:1500])
    print(f"{len(names) - failed}/{len(names)} programs link" + (stderr and "\n" + stderr or ""))
    sys.exit(1 if failed or any(p.returncode not in (0, 1) for p in procs) else 0)

if __name__ == "__main__":
    main()
