package org.valkyrienskies.mod.fabric.mixin.compat.ae2;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "appeng.block.networking.CableBusBlock", remap = false)
public abstract class MixinCableBusBlock {

    @ModifyVariable(method = "getPickBlock", at = @At("HEAD"), argsOnly = true, require = 0)
    private HitResult vs$localPick(final HitResult hit) {
        return hit instanceof final BlockHitResult block
            ? RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, block, false) : hit;
    }
}
