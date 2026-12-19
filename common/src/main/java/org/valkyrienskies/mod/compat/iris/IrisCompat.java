package org.valkyrienskies.mod.compat.iris;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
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

    public static boolean isIrisShaderActive() {
        IrisApi irisApi = IrisApi.getInstance();
        return irisApi != null && irisApi.isShaderPackInUse();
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
