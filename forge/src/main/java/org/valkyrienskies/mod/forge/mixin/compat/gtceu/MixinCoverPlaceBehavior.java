package org.valkyrienskies.mod.forge.mixin.compat.gtceu;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(targets = {
    "com.gregtechceu.gtceu.common.item.CoverPlaceBehavior",
    "com.gregtechceu.gtceu.common.item.behavior.CoverPlaceBehavior"
}, remap = false)
public abstract class MixinCoverPlaceBehavior {

    @WrapOperation(
        method = "onItemUseFirst",
        at = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/api/capability/ICoverable;rayTraceCoverableSide("
            + "Lcom/gregtechceu/gtceu/api/capability/ICoverable;Lnet/minecraft/world/entity/player/Player;)"
            + "Lnet/minecraft/core/Direction;"),
        require = 0
    )
    private Direction vs$shipCoverSide(@Coerce final Object coverable, final Player player,
        final Operation<Direction> original, final ItemStack stack, final UseOnContext context) {
        if (VSGameUtilsKt.isBlockInShipyard(context.getLevel(), context.getClickedPos())) {
            final HitResult hit = player.pick(player.getBlockReach(), 0.0f, false);
            if (hit instanceof MappedShipHit mapped) {
                final BlockHitResult local = mapped.getLocal();
                final Vec3 offset = local.getLocation().subtract(Vec3.atLowerCornerOf(local.getBlockPos()));
                return GTUtilInvoker.vs$determineWrenchingSide(local.getDirection(),
                    (float) offset.x, (float) offset.y, (float) offset.z);
            }
        }
        return original.call(coverable, player);
    }
}
