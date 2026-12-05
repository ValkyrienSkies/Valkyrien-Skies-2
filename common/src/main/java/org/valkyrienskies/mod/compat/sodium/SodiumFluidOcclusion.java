package org.valkyrienskies.mod.compat.sodium;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.fluid.FluidOcclusionRenderer;
import org.valkyrienskies.mod.common.fluid.FluidOcclusionTextureState;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;

public final class SodiumFluidOcclusion {
    private static FluidOcclusionTextureState textures;

    private SodiumFluidOcclusion() { }

    public static void begin() {
        begin(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
    }

    public static void begin(final int program) {
        if (program <= 0 || !FluidOcclusionRenderer.supportsProgram(program)) return;
        final var minecraft = Minecraft.getInstance();
        if (SodiumCompat.isRenderingShip() || minecraft.level == null) {
            FluidOcclusionRenderer.disableForProgram(program);
            return;
        }
        if (!FluidOcclusionRenderer.hasActiveCandidates(minecraft.level)) {
            FluidOcclusionRenderer.disableAndCleanup(program, minecraft.level);
            return;
        }
        final boolean irisActive = LoadedMods.getIris() && IrisCompat.isIrisShaderActive();
        final int active = irisActive ? GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) : GlStateManager._getActiveTexture();
        textures = new FluidOcclusionTextureState();
        final var camera = ShipRenderViews.getCameraPosition();
        try {
            FluidOcclusionRenderer.setupForProgram(program, level, camera.x, camera.y, camera.z);
        } catch (final RuntimeException exception) {
            end();
            throw exception;
        } finally {
            GlStateManager._activeTexture(active);
        }
    }

    public static void end() {
        if (textures == null) return;
        textures.close();
        textures = null;
    }
}
