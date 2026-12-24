package org.valkyrienskies.mod.forge.mixin.compat.createaddition;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "com.mrh0.createaddition.blocks.redstone_relay.RedstoneRelayBlockEntity", remap = false)
public abstract class MixinRedstoneRelayBlockEntity {
    @WrapOperation(
        method = "addToGoggleTooltip",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/HitResult;getLocation()"
            + "Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private Vec3 vs$relayHit(final HitResult hit, final Operation<Vec3> original) {
        return hit instanceof BlockHitResult block
            ? RaycastUtilsKt.blockHitForUse(Minecraft.getInstance().level, block, false).getLocation()
            : original.call(hit);
    }
}
