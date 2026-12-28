package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.SculkCatalystBlockEntity.CatalystListener;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.MappedShipHit;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Mixin(CatalystListener.class)
public abstract class MixinCatalystListener {
    @ModifyExpressionValue(method = "handleGameEvent", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;containing(Lnet/minecraft/core/Position;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos vs$seedOnDeck(final BlockPos original, final ServerLevel level, final GameEvent event,
        final GameEvent.Context context, final Vec3 position) {
        if (VSGameUtilsKt.getAllShips(level).isEmpty()) return original;
        final Vec3 feet = VSGameUtilsKt.toWorldCoordinates(level, position);
        final BlockHitResult floor = RaycastUtilsKt.clipIncludeShips(level, new ClipContext(
            feet.add(0, 0.125, 0), feet.subtract(0, 0.125, 0), ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, context.sourceEntity()));
        return floor instanceof MappedShipHit ? floor.getBlockPos().relative(floor.getDirection()) : original;
    }
}
