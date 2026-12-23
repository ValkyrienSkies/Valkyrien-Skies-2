#!/usr/bin/env python3
"""Writes autotest/motion_exact.txt (a ship's shadow, by day), motion_lamp.txt (its lamps, by night) and motion_packs.txt (both,
under shader packs)."""

HEAD = """# A moving ship has to look the same wherever it is. The camera goes with the ship, over a floor of one colour, so every shot of a
# view must be the same picture, pixel for pixel: what differs is tied to the world's grid. perf/motion_check.py compares them.
# Written by perf/gen_motion_exact.py.
#
# Off or fixed, because they differ between shots by themselves: block textures (one colour each), clouds, the clock and
# weather, mobs, the HUD, the flicker of block light; no horizon or edge of the floor in view; steps are sixteenths of a block,
# which floats hold exactly. (tp takes a coordinate without a decimal point for the middle of the block: always write one.)
#   m_<pose>_<view>_<n>   {poses}
#                         views: out, back (the ship from two sides), in (the floor under it, from inside its hull: its faces
#                         do not draw from within)
world {world}
wait-level
wait 40
run flat_textures white_concrete=e0e0e0 light_gray_concrete=b0b0b0 glowstone=d0c090
run steady_light
wait 100
hud off
fov 60
cmd gamemode spectator
cmd time set {time}
cmd gamerule doDaylightCycle false
cmd weather clear
cmd gamerule doWeatherCycle false
cmd gamerule doMobSpawning false
cmd difficulty peaceful
cmd kill @e[type=!player]
cmd fill -60 -61 -60 60 -61 60 minecraft:white_concrete
{build}
wait-ships 1
run use_shipified 0
run rotate_ship 0 0 0
wait 5"""
STEPS = [(0, 0), (0.0625, 0), (0.25, 0.1875), (0.5, 0.5), (0.8125, 0.375), (1, 0), (5.4375, -3.6875)]
FLOOR, BOTTOM = -60, -50


def views(gap):
    top = FLOOR + gap + 6
    return {"out": (-6.5, top, -7.5, -41, 48), "back": (7.5, top, 8.5, 139, 48), "in": (0.5, FLOOR + gap + 0.38, 0.5, -41, 50)}


def shot(name, view, x, z):
    cx, y, cz, yaw, pitch = view
    return (f"cmd tp @s {cx + x:.4f} {y - 1.62:.4f} {cz + z:.4f} {yaw} {pitch}\nlook {yaw} {pitch}\nwait 8\n"
            f"run frames settle 6\nscreenshot {name}")


def without_ship():
    """The same floor with the ship far off: what differs here is not the ship's doing."""
    out = ["run move_ship 0 200 0\nwait 40"]
    for i, (x, z) in enumerate(STEPS):
        out += [shot(f"m_noship_{v}_{i}", at, x, z) for v, at in views(2.5).items()]
    return out


def script(poses):
    out = []
    for name, gap, turn in poses:
        out.append("run rotate_ship %d %d %d\nwait 5" % turn)
        for i, (x, z) in enumerate(STEPS):
            out.append(f"run move_ship {x} {FLOOR + gap - BOTTOM} {z}\nwait 6")
            out += [shot(f"m_{name}_{v}_{i}", at, x, z) for v, at in views(gap).items()]
    # Sodium 0.9 fades in what it sees for the first time, and that is once the shaders are there.
    first = next(i for i, part in enumerate(out) if "screenshot" in part)
    out[first] = out[first].replace("wait 8", "wait 100", 1)
    return out


GRID, TURNED = (0, 0, 0), (17, 3, -4)
HULL = """cmd fill -4 {y} -3 4 {y2} 3 minecraft:light_gray_concrete
cmd fill -2 {y2} -1 2 {y3} 1 minecraft:light_gray_concrete
cmd fill 0 {y3} 0 4 {y3} 0 minecraft:light_gray_concrete"""
hull = HULL.format(y=-50, y2=-48, y3=-47)
box = "run shipify_box -4 -50 -3 4 -47 3"
day = HEAD.format(world="motion_exact", time="noon", build=f"{hull}\n{box}",
                  poses="poses: grid (over the floor by 2.5, in line with the world), high (the same, turned and tilted), low (by 0.4), noship (it is far away)")
open("autotest/motion_exact.txt", "w").write("\n".join(
    [day] + script([("grid", 2.5, GRID), ("high", 2.5, TURNED), ("low", 0.4, (17, 1, -1))]) + without_ship() + ["quit"]) + "\n")

# Lamps under the hull, on a side and on top. The same blocks once more in the world, out of sight, for what vanilla makes of them.
LAMPS = "cmd setblock {x} {y} -1 minecraft:glowstone\ncmd setblock {x2} {y} 1 minecraft:glowstone\ncmd setblock {x3} {y2} 0 minecraft:glowstone"
lamps = LAMPS.format(x=-2, x2=4, x3=-4, y=-50, y2=-49)
twin = "\n".join((
    "cmd fill 100 -61 -40 180 -61 40 minecraft:white_concrete",
    "cmd fill 136 -57 -3 144 -55 3 minecraft:light_gray_concrete",
    "cmd fill 138 -55 -1 142 -54 1 minecraft:light_gray_concrete",
    "cmd fill 140 -54 0 144 -54 0 minecraft:light_gray_concrete",
    "cmd setblock 138 -57 -1 minecraft:glowstone", "cmd setblock 144 -57 1 minecraft:glowstone",
    "cmd setblock 136 -56 0 minecraft:glowstone"))
night = HEAD.format(world="motion_lamp", time="midnight", build=f"{hull}\n{lamps}\n{box}\n{twin}",
                    poses="poses: lamp (over the floor by 3, in line with the world), lampturned. twin_world_<view> and twin_ship_<view>: "
                          "the same\n#                         blocks in the world, and as a ship in the same place on the grid")
out = [night] + script([("lamp", 3, GRID), ("lampturned", 3, TURNED)])
out.append("run rotate_ship 0 0 0\nwait 5\nrun move_ship 0 -7 0\nwait 20")
for v, (cx, y, cz, yaw, pitch) in views(3).items():
    out.append(shot(f"twin_ship_{v}", (cx, y, cz, yaw, pitch), 0, 0))
    out.append(shot(f"twin_world_{v}", (cx, y, cz, yaw, pitch), 140, 0).replace("wait 8", "wait 100", 1))
open("autotest/motion_lamp.txt", "w").write("\n".join(out + ["quit"]) + "\n")

# Under shader packs, made still by perf/still_packs.py, both in one: fewer places, and the shot without the ship.
out = [HEAD.format(world="motion_packs", time="noon", build=f"{hull}\n{lamps}\n{box}",
                   poses="poses: <pack>day and <pack>night, turned and tilted, over the floor by 2.5, its lamps on a side and under it. look_<pack>_<day|night>:\n"
                         "#                         packs as they are, for the eye")]
STEPS = STEPS[::2]
def look(name):
    return shot(f"look_{name}", (-8.5, FLOOR + 6.5, -9.5, -41, 38), 0, 0).replace("settle 6", "settle 40")
def day_and_night(name, does):
    parts = []
    for time in ("day", "night"):
        parts.append("cmd time set %s\nwait 60" % {"day": "noon", "night": "midnight"}[time])
        parts += does(f"{name}{time}")
    return parts
for pack in ("bsl", "complementary"):
    out.append(f"shaders pack still-{pack}.zip\nwait 40")
    out += day_and_night(pack, lambda name: [part for part in script([(name, 2.5, TURNED)]) if "_back_" not in part])
out.append("run move_ship 0 %s 0\nwait 6" % (FLOOR + 2.5 - BOTTOM))
for pack, file in (("none", None), ("bsl", "BSL_v10.1.3.zip"), ("complementary", "ComplementaryUnbound_r5.9.3.zip"), ("photon", "photon_v1.3b.zip"),
                   ("bliss", "Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip"), ("eclipse", "Eclipse-Shader")):
    out.append(f"shaders pack {file}\nwait 40" if file else "shaders off\nwait 40")
    out += day_and_night(pack + "_", lambda name: [look(name)])
open("autotest/motion_packs.txt", "w").write("\n".join(out + ["quit"]) + "\n")
