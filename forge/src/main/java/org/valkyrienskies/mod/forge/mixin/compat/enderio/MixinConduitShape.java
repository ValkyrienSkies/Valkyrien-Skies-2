package org.valkyrienskies.mod.forge.mixin.compat.enderio;

import com.enderio.conduits.common.ConduitShape;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(value = ConduitShape.class, remap = false)
public abstract class MixinConduitShape {
    @ModifyVariable(method = "getLookUpValue", at = @At("HEAD"), argsOnly = true, require = 0)
    private HitResult vs$localConduitHit(final HitResult hit) {
        return hit instanceof MappedShipHit mapped ? mapped.getLocal() : hit;
    }
}
