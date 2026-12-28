package org.valkyrienskies.mod.forge.mixin.compat.psi;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = "vazkii.psi.api.internal.Vector3", remap = false)
public abstract class MixinVector3 implements ShipSpellContext.AxialLook {
    @Unique private Vec3 vs$view;

    @Override
    public void vs$setView(final Vec3 view) {
        this.vs$view = view;
    }

    @Override
    public Vec3 vs$getView() {
        return this.vs$view;
    }
}
