#!/usr/bin/env python3
"""Compile-check VS's core shaders without launching a client.

usage: autotest/perf/glsl_check.py [shader ...]   (default: every core shader VS touches)

A GLSL error in an include shows up in game as "could not reload shaders", and under Oculus the
real cause is buried: Oculus's MixinProgram calls CallbackInfo.cancel() on a call site that is not
cancellable, so what you get is a CancellationException instead of the compile error. This runs
glslangValidator over each shader with its #moj_import includes inlined, so the error names the
file and line.

Includes resolve from VS's own shader directories first, then vanilla's, which are read straight
out of the Mojang-mapped jar. Only syntax and semantics are checked — no link, no driver.
"""
import os, re, subprocess, sys, tempfile, zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
MC_JAR = os.path.expanduser(
    "~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged/"
    "1.20.1-loom.mappings.1_20_1.layered+hash.40545-v2/"
    "minecraft-merged-1.20.1-loom.mappings.1_20_1.layered+hash.40545-v2.jar")

VS_DIRS = [
    "common/src/main/resources/assets/minecraft/shaders",
    "common/src/main/resources/assets/valkyrienskies/shaders",
    "forge/src/main/resources/assets/minecraft/shaders",
    "fabric/src/main/resources/assets/minecraft/shaders",
]

IMPORT_RE = re.compile(r"^\s*#moj_import\s*<([^>]+)>\s*$", re.M)


def vanilla_includes(dest):
    with zipfile.ZipFile(MC_JAR) as z:
        for name in z.namelist():
            if name.startswith("assets/minecraft/shaders/") and name.endswith(".glsl"):
                target = os.path.join(dest, name)
                os.makedirs(os.path.dirname(target), exist_ok=True)
                with z.open(name) as src, open(target, "wb") as out:
                    out.write(src.read())


def resolve(name, search, seen):
    if name in seen:
        raise SystemExit(f"{name}: circular #moj_import")
    seen.add(name)
    for base in search:
        path = os.path.join(base, name)
        if os.path.isfile(path):
            return open(path, errors="replace").read()
    raise SystemExit(f"cannot resolve #moj_import <{name}>")


def preprocess(text, search, seen):
    def replace(match):
        body = resolve(match.group(1), search, seen)
        # An include may carry its own #version so it can compile standalone; inlined, that would be a
        # second #version directive and the shader would not compile.
        body = re.sub(r"^\s*#version\b[^\n]*\n", "", body)
        return preprocess(body, search, set())
    return IMPORT_RE.sub(replace, text)


def main():
    shaders = sys.argv[1:]
    if not shaders:
        shaders = []
        for base in VS_DIRS:
            for sub in ("core",):
                directory = os.path.join(ROOT, base, sub)
                if os.path.isdir(directory):
                    for entry in sorted(os.listdir(directory)):
                        if entry.endswith(".fsh") or entry.endswith(".vsh"):
                            shaders.append(os.path.join(base, sub, entry))

    with tempfile.TemporaryDirectory() as tmp:
        vanilla_includes(tmp)
        search = []
        for d in VS_DIRS:
            base = os.path.join(ROOT, d)
            search += [base, os.path.join(base, "include"), os.path.join(base, "core")]
        search += [os.path.join(tmp, "assets/minecraft/shaders"),
                   os.path.join(tmp, "assets/minecraft/shaders/include")]
        failed = 0
        for shader in shaders:
            path = os.path.join(ROOT, shader)
            if not os.path.isfile(path):
                print(f"skip (absent): {shader}")
                continue
            stage = "frag" if shader.endswith(".fsh") else "vert"
            source = preprocess(open(path, errors="replace").read(), search, set())
            work = os.path.join(tmp, os.path.basename(shader))
            with open(work, "w") as out:
                out.write(source)
            result = subprocess.run(["glslangValidator", "-S", stage, "--quiet", work],
                                    capture_output=True, text=True)
            if result.returncode == 0:
                print(f"ok    {shader}")
            else:
                failed += 1
                print(f"FAIL  {shader}")
                for line in (result.stdout + result.stderr).strip().splitlines():
                    print(f"      {line}")
        print(f"\n{len(shaders) - failed} ok, {failed} failed")
        return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())