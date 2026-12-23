#!/usr/bin/env python3
"""Copies of shader packs with everything off that changes from frame to frame: still_packs.py <forge/run dir>

For the tests that compare pictures: anti-aliasing over time, noise, clouds, bloom, the sun's shadows. They go to shaderpacks/ as
still-<pack>.zip beside the originals, with their options in still-<pack>.zip.txt, where Iris keeps them.
"""
import shutil, sys
from pathlib import Path

PACKS = {
    "bsl": ("BSL_v10.1.3.zip", dict(TAA="false", FXAA="false", CLOUDS="0", LIGHT_SHAFT="false", SHADOW="false", AO="false", BLOOM="false", FOG="false")),
    "complementary": ("ComplementaryUnbound_r5.9.3.zip", dict(TAA_DEFINE="0", FXAA_DEFINE="-1", SHADOW_QUALITY="-1", SSAO_QUALI_DEFINE="0", CLOUD_STYLE_DEFINE="0", LIGHTSHAFT_QUALI_DEFINE="0", BLOOM_ENABLED="-1")),
}
packs = Path(sys.argv[1]) / "shaderpacks"
for name, (file, options) in PACKS.items():
    shutil.copy2(packs / file, packs / f"still-{name}.zip")
    (packs / f"still-{name}.zip.txt").write_text("".join(f"{k}={v}\n" for k, v in options.items()))
