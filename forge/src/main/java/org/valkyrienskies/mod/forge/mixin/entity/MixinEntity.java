package org.valkyrienskies.mod.forge.mixin.entity;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.valkyrienskies.mod.mixinducks.world.entity.ShipStepHeight;

@Mixin(Entity.class)
public abstract class MixinEntity implements ShipStepHeight {
    @Override
    public float vs$getStepHeight() {
        return Entity.class.cast(this).getStepHeight();
    }
}
