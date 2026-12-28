package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.entity.EntityProjectileSpell", remap = false)
public abstract class MixinProjectileSpell {
    @ModifyReturnValue(method = "transformHitResult", at = @At("RETURN"), require = 0)
    private HitResult vs$keepShipHit(final HitResult result, final HitResult hit) {
        if (!(hit instanceof MappedShipHit mapped) || !(result instanceof BlockHitResult block) ||
            !block.getBlockPos().equals(mapped.getBlockPos())) return result;
        return new MappedShipHit(block.getLocation(), new BlockHitResult(mapped.getLocal().getLocation(),
            block.getDirection(), block.getBlockPos(), block.isInside()));
    }
}
