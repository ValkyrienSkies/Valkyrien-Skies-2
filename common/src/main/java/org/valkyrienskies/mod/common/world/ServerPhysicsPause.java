package org.valkyrienskies.mod.common.world;

import org.valkyrienskies.core.internal.world.VsiPipeline;

public final class ServerPhysicsPause {
    private boolean worldTicked;
    private boolean paused;

    public ServerPhysicsPause() {
        this(false);
    }

    public ServerPhysicsPause(final boolean initiallyPaused) {
        paused = initiallyPaused;
    }

    public void beforeWorldTick(final VsiPipeline pipeline) {
        worldTicked = true;
        if (paused) {
            pipeline.setArePhysicsRunning(true);
            paused = false;
        }
    }

    public void afterServerTick(final VsiPipeline pipeline) {
        if (!worldTicked && pipeline.getArePhysicsRunning() && !pipeline.getDeleteResources()) {
            pipeline.setArePhysicsRunning(false);
            paused = true;
        }
        worldTicked = false;
    }
}
