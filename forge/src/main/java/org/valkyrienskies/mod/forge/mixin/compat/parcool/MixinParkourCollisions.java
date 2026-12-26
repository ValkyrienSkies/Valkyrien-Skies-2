package org.valkyrienskies.mod.forge.mixin.compat.parcool;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.util.ShipAwareCollisionUtil;

@Pseudo
@Mixin(targets = {
    "com.alrex.parcool.utilities.WorldUtil",
    "com.alrex.parcool.common.action.InteractingWallDirection",
    "com.alrex.parcool.common.action.impl.HangOn",
    "com.alrex.parcool.common.action.impl.ClimbUp",
    "com.alrex.parcool.common.action.impl.WallRun",
    "com.alrex.parcool.common.action.impl.Castaway",
    "com.alrex.parcool.common.action.impl.Dive"
}, remap = false)
public abstract class MixinParkourCollisions {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z",
        remap = true), require = 0)
    private static boolean vs$checkShipBlocks(final Level level, final Entity entity, final AABB bounds,
        final Operation<Boolean> original) {
        return original.call(level, entity, bounds) && ShipAwareCollisionUtil.noShipCollision(level, bounds);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/phys/AABB;)Z",
        remap = true), require = 0)
    private static boolean vs$checkShipSpace(final Level level, final AABB bounds, final Operation<Boolean> original) {
        return original.call(level, bounds) && ShipAwareCollisionUtil.noShipCollision(level, bounds);
    }
}
