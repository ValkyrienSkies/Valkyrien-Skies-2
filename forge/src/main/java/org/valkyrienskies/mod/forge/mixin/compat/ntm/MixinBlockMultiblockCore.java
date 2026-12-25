package org.valkyrienskies.mod.forge.mixin.compat.ntm;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.hbm.blocks.multiblock.BlockMultiblockCore", remap = false)
public abstract class MixinBlockMultiblockCore {

    @WrapOperation(
        method = "isWithinInteractionRange",
        at = @At(value = "INVOKE", target = "Ldev/golem/core/world/SubLevels;distanceSq(Lnet/minecraft/world/level/Level;DDDDDD)D"),
        require = 0
    )
    private static double vs$distanceToCore(final Level level, final double x, final double y, final double z,
        final double playerX, final double playerY, final double playerZ, final Operation<Double> original) {
        final Vec3 center = VSGameUtilsKt.toWorldCoordinates(level, new Vec3(x, y, z));
        return original.call(level, center.x, center.y, center.z, playerX, playerY, playerZ);
    }
}
