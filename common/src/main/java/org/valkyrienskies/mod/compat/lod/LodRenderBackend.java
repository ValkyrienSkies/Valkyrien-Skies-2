package org.valkyrienskies.mod.compat.lod;

public interface LodRenderBackend {

    String name();

    int renderDistanceBlocks();

    boolean depthForThisFrame(LodDepth out);

    float overpaintDistanceBlocks(float partialTick);

    default float nearClipDistanceBlocks(final float partialTick) {
        return 0.0f;
    }

    boolean fogFractions(float[] out);

    default String lastFailureReason() {
        return "";
    }

    default void close() {
    }
}
