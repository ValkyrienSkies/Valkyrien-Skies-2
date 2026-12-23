package org.valkyrienskies.mod.compat.flooding.shaders;

import java.util.HashMap;
import java.util.Map;
import net.irisshaders.iris.vertices.IrisExtendedBufferBuilder;
import org.lwjgl.opengl.GL20;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.BlockSensitiveBufferBuilder;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.material.FluidState;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;

public final class NativeFluidCompat {
    public static boolean drawing;
    private static final Map<Integer, Integer> SIM_UNIFORMS = new HashMap<>();
    private NativeFluidCompat() { }

    /** Whether our fluids are drawn by the pack's own water program: under any pack (IrisWaterShader patches it). */
    public static boolean active() {
        return LoadedMods.getIris() && IrisCompat.isIrisShaderActive();
    }

    public static ShaderInstance shader(final boolean opaque) {
        if (!active() || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) return null;
        return pipeline.getShaderMap().getShader(opaque ? ShaderKey.TERRAIN_SOLID : ShaderKey.TERRAIN_TRANSLUCENT);
    }

    public static void beginFluid(final BufferBuilder builder, final FluidState fluid,
        final int x, final int y, final int z) {
        final var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        final int id = fluid == null || ids == null ? -1 : ids.getInt(fluid.createLegacyBlock());
        ((BlockSensitiveBufferBuilder) builder).beginBlock((short) id, (short) 1, x, y, z);
    }

    public static void endFluid(final BufferBuilder builder) {
        ((BlockSensitiveBufferBuilder) builder).endBlock();
    }

    public static void interfaceFace(final BufferBuilder builder, final boolean value) {
        final var extended = (IrisExtendedBufferBuilder) builder;
        ((BlockSensitiveBufferBuilder) builder).beginBlock(extended.iris$currentBlock(), (short) (value ? 2 : 1),
            extended.iris$currentLocalPosX(), extended.iris$currentLocalPosY(), extended.iris$currentLocalPosZ());
    }

    public static void apply(final ShaderInstance shader) {
        if (!active()) return;
        final int location = SIM_UNIFORMS.computeIfAbsent(shader.getId(),
            program -> GL20.glGetUniformLocation(program, "vs_SimFluid"));
        if (location >= 0) GL20.glUniform1i(location, drawing ? 1 : 0);
    }

    public static void clear() {
        SIM_UNIFORMS.clear();
        drawing = false;
    }
}
