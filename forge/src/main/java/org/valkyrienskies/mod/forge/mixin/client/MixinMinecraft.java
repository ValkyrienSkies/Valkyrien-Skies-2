package org.valkyrienskies.mod.forge.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Mixin(Minecraft.class)
public abstract class MixinMinecraft {
    @Shadow
    public ClientLevel level;

    @ModifyArg(method = "pickBlock", index = 0, at = @At(value = "INVOKE", remap = false,
        target = "Lnet/minecraft/world/level/block/state/BlockState;getCloneItemStack(Lnet/minecraft/world/phys/HitResult;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/item/ItemStack;"))
    private HitResult vs$localPickHit(final HitResult hit) {
        return hit instanceof BlockHitResult blockHit ? RaycastUtilsKt.blockHitForUse(level, blockHit) : hit;
    }
}
