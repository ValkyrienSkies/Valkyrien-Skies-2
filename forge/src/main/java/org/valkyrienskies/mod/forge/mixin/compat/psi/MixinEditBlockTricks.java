package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = {
    "vazkii.psi.common.spell.trick.block.PieceTrickBreakBlock",
    "vazkii.psi.common.spell.trick.block.PieceTrickCollapseBlock",
    "vazkii.psi.common.spell.trick.block.PieceTrickMoveBlock",
    "vazkii.psi.common.spell.trick.block.PieceTrickSmeltBlock"
}, remap = false)
public abstract class MixinEditBlockTricks {
    @ModifyExpressionValue(
        method = "execute",
        at = @At(value = "INVOKE", target = "Lvazkii/psi/api/internal/Vector3;toBlockPos()Lnet/minecraft/core/BlockPos;"),
        require = 0
    )
    private BlockPos vs$projectileTarget(final BlockPos pos, @Coerce final Object context) {
        final BlockHitResult hit = ((ShipSpellContext) context).vs$getImpactAt(pos);
        return hit == null ? pos : hit.getBlockPos();
    }
}
