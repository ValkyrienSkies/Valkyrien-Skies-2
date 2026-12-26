package org.valkyrienskies.mod.mixin.mod_compat.sodiumextras;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = {"toni.sodiumextras.feature.Culling", "toni.sodiumextras.EmbyTools"}, remap = false)
public abstract class MixinCulling {
    @ModifyVariable(method = "cullBlockEntity", at = @At("HEAD"), argsOnly = true, require = 0)
    private static Vec3 vs$cameraForShip(final Vec3 camera, @Local(argsOnly = true) final BlockEntity blockEntity) {
        return blockEntity != null && blockEntity.getLevel() instanceof ClientLevel level
            ? vs$shiftCamera(level, blockEntity.getBlockPos(), camera) : camera;
    }

    @ModifyVariable(method = "isEntityWithinDistance*", at = @At("HEAD"), argsOnly = true, require = 0)
    private static Vec3 vs$legacyCamera(final Vec3 camera, @Local(argsOnly = true) final BlockPos pos) {
        return vs$shiftCamera(Minecraft.getInstance().level, pos, camera);
    }

    @Unique
    private static Vec3 vs$shiftCamera(final ClientLevel level, final BlockPos pos, final Vec3 camera) {
        if (level == null || camera == null || pos == null || !VSGameUtilsKt.isBlockInShipyard(level, pos)) return camera;
        final Vec3 origin = Vec3.atLowerCornerOf(pos);
        return camera.subtract(VSGameUtilsKt.toWorldRenderCoordinates(level, origin)).add(origin);
    }

    @Unique
    private static Vec3 vs$worldPosition(final Entity entity, final LocalRef<Vec3> resolved) {
        if (resolved.get() == null) {
            final Vec3 pos = entity.position();
            resolved.set(entity.level() instanceof ClientLevel level
                ? VSGameUtilsKt.toWorldRenderCoordinates(level, pos) : pos);
        }
        return resolved.get();
    }

    @ModifyExpressionValue(method = {"cullEntity", "isEntityWithinDistance*"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getX()D", remap = true), require = 0)
    private static double vs$entityX(final double value, @Local(argsOnly = true) final Entity entity,
        @Share("vs_position") final LocalRef<Vec3> position) {
        final Vec3 world = vs$worldPosition(entity, position);
        return world == entity.position() ? value : world.x;
    }

    @ModifyExpressionValue(method = {"cullEntity", "isEntityWithinDistance*"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getY()D", remap = true), require = 0)
    private static double vs$entityY(final double value, @Local(argsOnly = true) final Entity entity,
        @Share("vs_position") final LocalRef<Vec3> position) {
        final Vec3 world = vs$worldPosition(entity, position);
        return world == entity.position() ? value : world.y;
    }

    @ModifyExpressionValue(method = {"cullEntity", "isEntityWithinDistance*"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getZ()D", remap = true), require = 0)
    private static double vs$entityZ(final double value, @Local(argsOnly = true) final Entity entity,
        @Share("vs_position") final LocalRef<Vec3> position) {
        final Vec3 world = vs$worldPosition(entity, position);
        return world == entity.position() ? value : world.z;
    }
}
