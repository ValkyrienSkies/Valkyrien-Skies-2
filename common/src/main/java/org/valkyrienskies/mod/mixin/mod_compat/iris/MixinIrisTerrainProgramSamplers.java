package org.valkyrienskies.mod.mixin.mod_compat.iris;

import java.util.HashSet;
import java.util.Set;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gl.program.ProgramSamplers", remap = false)
public abstract class MixinIrisTerrainProgramSamplers {
    @ModifyVariable(method = "builder", at = @At("HEAD"), argsOnly = true)
    private static Set<Integer> vs$reserveTerrainLightingUnits(
        final Set<Integer> reserved,
        final int program,
        final Set<Integer> original
    ) {
        final boolean terrainLighting =
            GL20.glGetUniformLocation(program, "u_VsShipEmitters") >= 0 ||
            GL20.glGetUniformLocation(program, "u_VsShipOccluders") >= 0;
        final boolean terrainWorldLight =
            GL20.glGetUniformLocation(program, "u_VsLightSections") >= 0 ||
            GL20.glGetUniformLocation(program, "u_VsLightLut") >= 0;
        final boolean terrainBiome =
            GL20.glGetUniformLocation(program, "u_VsBiomeSections") >= 0 ||
            GL20.glGetUniformLocation(program, "u_VsBiomeLut") >= 0;
        // The compute flood's sections, the ship light the terrain patch samples. Left unreserved, Iris hands these
        // units to the pack's own samplers too, and each frame's last bind wins: the flood flickered.
        final boolean terrainFlood =
            GL20.glGetUniformLocation(program, "u_VsWorldFromShipSections") >= 0 ||
            GL20.glGetUniformLocation(program, "u_VsWorldFromShipLut") >= 0;
        if (!terrainLighting && !terrainWorldLight && !terrainBiome && !terrainFlood) {
            return reserved;
        }

        final Set<Integer> result = new HashSet<>(reserved);
        if (terrainLighting) {
            result.add(SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT);
            result.add(SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
        }
        if (terrainWorldLight) {
            result.add(SodiumCompat.LIGHT_SECTIONS_TEXTURE_UNIT);
            result.add(SodiumCompat.LIGHT_LUT_TEXTURE_UNIT);
        }
        if (terrainBiome) {
            result.add(SodiumCompat.BIOME_SECTIONS_TEXTURE_UNIT);
            result.add(SodiumCompat.BIOME_LUT_TEXTURE_UNIT);
        }
        if (terrainFlood) {
            result.add(SodiumCompat.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT);
            result.add(SodiumCompat.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        }
        return result;
    }
}
