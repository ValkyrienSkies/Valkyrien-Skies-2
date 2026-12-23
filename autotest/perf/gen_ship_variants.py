#!/usr/bin/env python3
"""Writes autotest/ship_variants_{small,large}.txt, which perf/ship_variants.sh runs.

  gen_ship_variants.py [name=DEFINE+DEFINE ...]

Each name is a variant of the Sodium ship shaders built with those defines; "opt", with none, is always measured. With
no names, the renderers take turns instead: batched, Sodium with ships together, Sodium with ships one by one.
"""
import sys

variants = [("opt", "")] + [(a.split("=")[0], a.split("=")[1].replace("+", " ")) for a in sys.argv[1:]]

HEAD = """# Sodium ship shader variants against BATCHED, in one launch so frame times compare. Written by
# perf/gen_ship_variants.py, run with perf/ship_variants.sh. {what}
world ship_variants
wait-level
wait 40
hud off
cmd gamemode spectator
cmd time set noon
cmd gamerule doDaylightCycle false
cmd weather clear
cmd gamerule doMobSpawning false
cmd difficulty peaceful
cmd kill @e[type=!player]
"""

TOWER = """cmd tp @s 0 -60 -6 0 30
look 0 30
wait 40
cmd vs perf-test jenga 20
wait-ships 60
cmd vs set-static @v true
wait 40
"""

WALL = """cmd tp @s 72 10 -40 0 0
wait 40
run ship_field 6 5 16 0 -50 0 minecraft:oak_planks
wait-ships 60
wait 100
"""


def view(x, y, z, yaw, pitch):
    return f"cmd tp @s {x} {y} {z} {yaw} {pitch}\nlook {yaw} {pitch}\nwait 40\n"


# scene -> what it is, how to build it, and its views
SCENES = {
    "small": ("60 three-block ships, a jenga tower, frozen: from just outside, and (inside) from within a block of it,\n"
              "# where every face on screen is one the next layer covers, the most AO there can be.", TOWER,
              {"small": view(3.9, -52.5, -5.2, 32, 0), "inside": view(1.5, -48, -1, 0, 20)}),
    "large": ("Two staggered walls of 30 turned 16^3 ships filling the view, from in front (large) and close up (largenear).", WALL,
              {"large": view(72, 10, -40, 0, 0), "largenear": view(60, 12, -14, 20, 10)}),
}

for scene, (what, setup, views) in SCENES.items():
    out = HEAD.format(what=what) + setup

    def batched(n):
        lines = "run renderer BATCHED\nwait 60\n"
        for name, at in views.items():
            lines += at + f"run compare {name} 1 1500 batched{n}\n"
            if n == 1:
                lines += f"screenshot sv_{name}_batched\n"
        return lines

    if not variants[1:]:
        # The renderers against each other, taking turns: batched, ships one by one, ships together.
        out += "run renderer VANILLA\nwait 60\nrun ship_indirect off\nwait 20\nrun ship_indirect on\nwait 20\n"
        for name, at in views.items():
            out += at
            for turn in range(1, 6):
                out += f"run renderer BATCHED\nwait 40\nrun compare {name} 1 1000 batched{turn}\n"
                out += f"run renderer VANILLA\nwait 40\nrun compare {name} 1 1000 together{turn}\n"
                if turn == 1:
                    out += f"screenshot sv_{name}_opt\n"
                out += f"run ship_indirect off\nwait 5\nrun compare {name} 1 1000 solo{turn}\n"
                if turn == 1:
                    out += f"screenshot sv_{name}_solo\n"
                out += "run ship_indirect on\n"
        open(f"autotest/ship_variants_{scene}.txt", "w").write(out + "quit\n")
        continue

    # Batched first and last: a renderer switch rebuilds everything, so it cannot take turns with the variants.
    out += batched(1) + "run renderer VANILLA\nwait 40\n"
    for name, at in views.items():
        out += at
        for n, defines in variants:
            # The driver builds a variant's programs on its first frame.
            out += f"run shader_defines {defines}\nwait 10\nscreenshot sv_{name}_{n}\n"
        out += f"run compare {name} {max(6, 36 // len(variants))} 60 " + " ".join(f"{n}={d.replace(' ', '+')}" for n, d in variants) + "\n"
    # The same ships drawn one by one, as without ShipIndirectDraw.
    out += "run shader_defines\nrun ship_indirect off\n"
    for name, at in views.items():
        out += at + f"wait 10\nscreenshot sv_{name}_solo\nrun compare {name} 1 1500 solo\n"
    out += "run ship_indirect on\nwait 10\n"
    out += batched(2) + "quit\n"
    open(f"autotest/ship_variants_{scene}.txt", "w").write(out)
