package org.valkyrienskies.mod.mixin.mod_compat.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Keeps Iris's {@code at_midBlock} exact for ship blocks.
 *
 * <p>Iris hands the meshing loop's absolute block coordinates to {@code setLocalPos}, and the vertex encoder then
 * computes each vertex's offset to its block centre as {@code (float) localPos + 0.5f - vertex.x}, with the vertex
 * relative to its section. That is only right because the packed result wraps modulo 4 blocks
 * ({@code (int) (offset * 64) & 255}), so the section origin cancels. In the shipyard, X and Z are in the tens of
 * millions, past where a float can hold the {@code + 0.5}: every ship vertex's block centre came out half a block
 * off on both axes. Packs that voxelise terrain from it (Eclipse's floodfill) then filed a ship's blocks into the
 * neighbouring cells -- a glowstone ship boxed in by logs shone out through them -- and which neighbour won turned
 * on camera-dependent rounding, so the light flickered as the player moved.
 *
 * <p>The coordinates within the section give the same packed value for every block whose coordinates a float can
 * hold, since the section origin is a multiple of 16, and the exact one for the rest.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.compat.sodium.impl.block_context.BlockContextHolder", remap = false)
public abstract class MixinIrisBlockContextHolder {
    @ModifyVariable(method = "setLocalPos", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int vs$sectionLocalX(final int x) {
        return x & 15;
    }

    @ModifyVariable(method = "setLocalPos", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private int vs$sectionLocalY(final int y) {
        return y & 15;
    }

    @ModifyVariable(method = "setLocalPos", at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private int vs$sectionLocalZ(final int z) {
        return z & 15;
    }
}
