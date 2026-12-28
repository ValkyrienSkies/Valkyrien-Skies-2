package org.valkyrienskies.mod.compat.flooding.shaders;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import net.irisshaders.iris.vertices.IrisExtendedBufferBuilder;
import org.lwjgl.opengl.GL20;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.BlockSensitiveBufferBuilder;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.material.FluidState;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.flooding.shaders.iterationrp.IterationRpFluidCompat;
import org.valkyrienskies.mod.compat.iris.IrisCompat;

public final class NativeFluidCompat {
    public static boolean drawing;
    private static final Map<Integer, Integer> SIM_UNIFORMS = new HashMap<>();
    private NativeFluidCompat() { }

    private static WeakReference<ShaderPack> lastPack = new WeakReference<>(null);
    private static FluidShaderPack lastSelection = FluidShaderPack.NONE;

    private static FluidShaderPack selected() {
        final ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) return FluidShaderPack.identify(Iris.getCurrentPackName(), null);
        if (lastPack.get() != pack) {
            lastSelection = FluidShaderPack.identify(Iris.getCurrentPackName(),
                pack.getLanguageMap().getTranslations("en_us"));
            lastPack = new WeakReference<>(pack);
        }
        if (lastSelection == FluidShaderPack.NONE && IterationRpFluidCompat.matchesPack(pack)) {
            return FluidShaderPack.ITERATION_RP;
        }
        return lastSelection;
    }

    public static boolean active() {
        return LoadedMods.getIris() && IrisCompat.isIrisShaderActive() && selected() != FluidShaderPack.NONE;
    }

    public static boolean complementarySelected() {
        return selected() == FluidShaderPack.COMPLEMENTARY;
    }

    public static boolean photonSelected() {
        return selected() == FluidShaderPack.PHOTON;
    }

    public static boolean blissSelected() {
        return selected() == FluidShaderPack.BLISS;
    }

    public static boolean derivativeSelected() {
        return selected() == FluidShaderPack.DERIVATIVE;
    }

    public static boolean iterationRpSelected() {
        return selected() == FluidShaderPack.ITERATION_RP;
    }

    public static boolean bslSelected() {
        return selected() == FluidShaderPack.BSL;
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
        lastPack.clear();
        drawing = false;
    }
}
