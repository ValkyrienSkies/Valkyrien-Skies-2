package org.valkyrienskies.mod.forge.mixin.compat.codechicken;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Pseudo
@Mixin(targets = "codechicken.lib.raytracer.RayTracer", remap = false)
public abstract class MixinRayTracer {

    @WrapOperation(
        method = "retraceBlock",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/VoxelShape;clip("
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/core/BlockPos;)"
            + "Lnet/minecraft/world/phys/BlockHitResult;", remap = true),
        require = 0
    )
    private static BlockHitResult vs$tracePart(final VoxelShape shape, final Vec3 from, final Vec3 to,
        final BlockPos pos, final Operation<BlockHitResult> original, final BlockGetter blocks, final Player player) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(player.level(), pos);
        if (ship == null || VSGameUtilsKt.isBlockInShipyard(player.level(), from)) {
            return original.call(shape, from, to, pos);
        }
        final Vec3 eye = player.getEyePosition();
        final Vec3 start = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), eye);
        final Vec3 end = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), eye.add(to.subtract(from)));
        return original.call(shape, start, end, pos);
    }
}
