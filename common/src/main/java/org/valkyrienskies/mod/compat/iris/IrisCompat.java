package org.valkyrienskies.mod.compat.iris;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.option.MergedStringOption;
import net.irisshaders.iris.shaderpack.option.OptionSet;
import net.irisshaders.iris.shaderpack.option.values.OptionValues;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pipeline.SodiumTerrainPipeline;
import net.irisshaders.iris.gl.blending.DepthColorStorage;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ExtendingBufferBuilder;

public class IrisCompat {
    private static final Runnable NOTHING = () -> { };

    public static void unlockDepthColor() {
        DepthColorStorage.unlockDepthColor();
    }

    public static boolean isDepthColorLocked() {
        return DepthColorStorage.isDepthColorLocked();
    }

    /**
     * Vertex input locations, in VS's chunk attribute order (a_Position, a_PosId, a_Color, a_TexCoord,
     * a_LightAndData, a_LightCoord), that Oculus's region vertex arrays use for meshes of this type — or null when
     * the type is not Oculus's extended format and Sodium's own binding points apply.
     *
     * <p>The extended format keeps Sodium's four inputs at the same byte offsets and encodings, but Oculus binds them
     * one location higher than Sodium does, at its own {@link net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints}.
     */
    public static int[] extendedChunkAttributeLocations(
        final me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType vertexType) {
        if (vertexType != net.irisshaders.iris.compat.sodium.impl.vertex_format.IrisModelVertexFormats.MODEL_VERTEX_XHFP) {
            return null;
        }
        return new int[] {
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_POSITION_ID,
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_POSITION_ID,
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_COLOR,
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_BLOCK_TEXTURE,
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_LIGHT_TEXTURE,
            net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints.ATTRIBUTE_LIGHT_TEXTURE,
        };
    }

    /**
     * Runs a draw with vanilla RenderType shaders even while a shader pack is rendering the world.
     *
     * <p>Iris swaps RenderType shaders for its own G-buffer programs only while it renders the world <em>and</em>
     * believes the main framebuffer is bound; it learns the second from {@code RenderTarget#bindWrite}. A ship
     * portrait draws into the caller's framebuffer, which may have been bound by raw GL, and with the swap in
     * place its block entities would land in the pack's G-buffers instead. Afterwards the flag is set back the
     * way Iris itself sets it — from whether the framebuffer actually bound is the main one.
     */
    public static void withVanillaRenderTypeShaders(final Runnable draw) {
        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline == null) {
            draw.run();
            return;
        }
        pipeline.getRenderTargetStateListener().setIsMainBound(false);
        try {
            draw.run();
        } finally {
            final int bound = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            pipeline.getRenderTargetStateListener().setIsMainBound(
                bound == net.minecraft.client.Minecraft.getInstance().getMainRenderTarget().frameBufferId);
        }
    }

    public static boolean isIrisShaderActive() {
        IrisApi irisApi = IrisApi.getInstance();
        return irisApi != null && irisApi.isShaderPackInUse();
    }

    /**
     * Returns true only when the active Iris/Oculus pack supplies terrain
     * programs. A minimal pack can be active without overriding terrain; in
     * that case VS must keep using its vanilla Sodium programs.
     */
    public static boolean hasTerrainShaderOverride() {
        if (!isIrisShaderActive()) {
            return false;
        }

        // Shader-pack state changes before Oculus finishes replacing its
        // world pipeline. During that transition there is no safe proof that
        // terrain uses Sodium's vanilla programs, so keep the original Iris
        // gate closed. Selecting a VS program in this window leaves Oculus's
        // samplers/framebuffer attached to the wrong GL program and produces
        // blank terrain.
        return Iris.getPipelineManager().getPipeline()
            .map(pipeline -> pipeline.getSodiumTerrainPipeline())
            .map(IrisCompat::hasTerrainSource)
            .orElse(true);
    }

    private static boolean hasTerrainSource(final SodiumTerrainPipeline terrain) {
        final Optional<String> solidVertex = terrain.getTerrainSolidVertexShaderSource();
        final Optional<String> solidFragment = terrain.getTerrainSolidFragmentShaderSource();
        final Optional<String> cutoutVertex = terrain.getTerrainCutoutVertexShaderSource();
        final Optional<String> cutoutFragment = terrain.getTerrainCutoutFragmentShaderSource();
        final Optional<String> translucentVertex = terrain.getTranslucentVertexShaderSource();
        final Optional<String> translucentFragment = terrain.getTranslucentFragmentShaderSource();

        // Oculus 1.8 temporarily exposes null getters while building/reloading
        // the pipeline. Null means "unknown", not "the pack has no override".
        // Only six non-null Optional.empty() values prove that a minimal pack
        // deliberately omitted all terrain programs.
        if (solidVertex == null || solidFragment == null ||
            cutoutVertex == null || cutoutFragment == null ||
            translucentVertex == null || translucentFragment == null) {
            return true;
        }

        return solidVertex.isPresent() || solidFragment.isPresent() ||
            cutoutVertex.isPresent() || cutoutFragment.isPresent() ||
            translucentVertex.isPresent() || translucentFragment.isPresent();
    }

    /**
     * Whether the active shader pack has temporal anti-aliasing on, from its own settings: each option's value as
     * set in the pack's settings, or its default where it was never changed. Packs switch TAA one of two ways, and
     * it is on when every switch the pack has is:
     * <ul>
     *   <li>a boolean option {@code TAA} (BSL, Eclipse);</li>
     *   <li>a choice {@code TAA_MODE}, off at the value the pack's own English labels call "off" (Amethyst:
     *       "OFF"), or at 0 where it labels none. In a pack that also has the boolean (BSL), it picks a style and
     *       labels no value off.</li>
     * </ul>
     * A pack with neither has no TAA this can see.
     */
    public static boolean shaderPackUsesTaa() {
        final Optional<ShaderPack> pack = Iris.getCurrentPack();
        if (pack.isEmpty()) return false;
        final OptionValues values = pack.get().getShaderPackOptions().getOptionValues();
        final OptionSet options = values.getOptionSet();
        final boolean hasSwitch = options.getBooleanOptions().containsKey("TAA");
        final MergedStringOption mode = options.getStringOptions().get("TAA_MODE");
        if (!hasSwitch && mode == null) return false;
        if (hasSwitch && !values.getBooleanValueOrDefault("TAA")) return false;
        if (mode != null) {
            final String value = values.getStringValueOrDefault("TAA_MODE");
            final Map<String, String> labels = pack.get().getLanguageMap().getTranslations("en_us");
            boolean labelsOff = false;
            boolean isOff = false;
            for (final String allowed : mode.getOption().getAllowedValues()) {
                final String label = labels == null ? null : labels.get("value.TAA_MODE." + allowed);
                // Labels carry formatting codes and remarks: "OFF §c[-]".
                final boolean off = label != null
                    && label.replaceAll("§.", "").trim().toLowerCase(Locale.ROOT).matches("off\\b.*");
                labelsOff |= off;
                if (allowed.equals(value)) isOff = off;
            }
            if (labelsOff ? isOff : "0".equals(value) && !hasSwitch) return false;
        }
        return true;
    }

    public static boolean isRenderingShadowPass() {
        IrisApi irisApi = IrisApi.getInstance();
        return irisApi != null && irisApi.isRenderingShadowPass();
    }

    /** Begin without Iris widening the format, for buffers whose vertex layout is read at fixed offsets. */
    public static void beginWithoutExtending(final BufferBuilder builder, final VertexFormat.Mode mode,
        final VertexFormat format) {
        ((ExtendingBufferBuilder) builder).iris$beginWithoutExtending(mode, format);
    }

    public static Runnable beginBlockProgram() {
        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline == null) {
            return NOTHING;
        }
        final WorldRenderingPhase phase = pipeline.getPhase();
        final int blockEntity = CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity();
        pipeline.setPhase(WorldRenderingPhase.BLOCK_ENTITIES);
        // Not a block entity: no leftover id, which the pack would use to pick a material.
        CapturedRenderingState.INSTANCE.setCurrentBlockEntity(0);
        return () -> {
            CapturedRenderingState.INSTANCE.setCurrentBlockEntity(blockEntity);
            pipeline.setPhase(phase);
        };
    }
}
