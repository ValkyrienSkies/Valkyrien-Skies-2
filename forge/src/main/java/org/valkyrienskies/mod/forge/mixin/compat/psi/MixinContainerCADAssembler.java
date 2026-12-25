package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "vazkii.psi.common.block.tile.container.ContainerCADAssembler", remap = false)
public abstract class MixinContainerCADAssembler {

    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D", remap = true),
        require = 0
    )
    private double vs$assemblerDistance(final BlockPos pos, final Position point, final Operation<Double> original,
        final Player player) {
        if (!VSGameUtilsKt.isBlockInShipyard(player.level(), pos)) {
            return original.call(pos, point);
        }
        final Vec3 center = VSGameUtilsKt.toWorldCoordinates(player.level(), Vec3.atCenterOf(pos));
        return center.distanceToSqr(point.x(), point.y(), point.z());
    }
}
