package org.valkyrienskies.mod.mixin.mod_compat.sodiumextras;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "toni.sodiumextras.feature.Culling", remap = false)
public abstract class MixinCulling {
    @ModifyVariable(method = "cullBlockEntity", at = @At("HEAD"), argsOnly = true, require = 0)
    private static Vec3 vs$cameraForShip(final Vec3 camera, @Local(argsOnly = true) final BlockEntity blockEntity) {
        if (camera == null || blockEntity == null || !(blockEntity.getLevel() instanceof ClientLevel level)
            || !VSGameUtilsKt.isBlockInShipyard(level, blockEntity.getBlockPos())) {
            return camera;
        }
        final Vec3 origin = Vec3.atLowerCornerOf(blockEntity.getBlockPos());
        return camera.subtract(VSGameUtilsKt.toWorldRenderCoordinates(level, origin)).add(origin);
    }
}
