package org.valkyrienskies.mod.forge.mixin.compat.powergrid;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.forge.compat.powergrid.PowerGridCompat;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.kinetics.generator.winding.WindingItem", remap = false)
public abstract class MixinWindingItem {
    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lorg/patryk3211/powergrid/kinetics/generator/winding/"
            + "WindingItem;isPlacementAxisAligned(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Z"),
        require = 0
    )
    private boolean vs$checkShafts(final BlockPos a, final BlockPos b, final Operation<Boolean> original,
        final UseOnContext context) {
        return PowerGridCompat.canConnect(context.getLevel(), a, b) && original.call(a, b);
    }
}
