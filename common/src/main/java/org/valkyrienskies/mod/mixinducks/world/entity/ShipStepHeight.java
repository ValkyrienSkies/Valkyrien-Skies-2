package org.valkyrienskies.mod.mixinducks.world.entity;

import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

public interface ShipStepHeight {
    float vs$getStepHeight();

    static float get(@Nullable final Entity entity) {
        if (entity == null) return 0.0F;
        return entity instanceof ShipStepHeight step ? step.vs$getStepHeight() : entity.maxUpStep();
    }
}
