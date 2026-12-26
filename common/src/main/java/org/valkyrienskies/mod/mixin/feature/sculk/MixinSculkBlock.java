package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.SculkBlock;
import net.minecraft.world.level.block.SculkSpreader.ChargeCursor;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(SculkBlock.class)
public abstract class MixinSculkBlock {
    @ModifyVariable(method = "attemptUseCharge", at = @At("HEAD"), argsOnly = true)
    private BlockPos vs$catalystInCursorFrame(final BlockPos origin, @Local(argsOnly = true) final ChargeCursor cursor,
        @Local(argsOnly = true) final LevelAccessor accessor) {
        if (!(accessor instanceof Level level)) return origin;
        final Ship target = VSGameUtilsKt.getShipManagingPos(level, cursor.getPos());
        if (target == VSGameUtilsKt.getShipManagingPos(level, origin)) return origin;
        final Vec3 world = VSGameUtilsKt.toWorldCoordinates(level, origin.getCenter());
        if (target == null) return BlockPos.containing(world);
        final Vector3d local = target.getWorldToShip().transformPosition(new Vector3d(world.x, world.y, world.z));
        return BlockPos.containing(local.x, local.y, local.z);
    }
}
