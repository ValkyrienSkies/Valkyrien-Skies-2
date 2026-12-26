package org.valkyrienskies.mod.mixin.client.renderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.CompassItemPropertyFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.assembly.SeamlessChunksManager;
import org.valkyrienskies.mod.common.render.batched.DistantShips;

@Mixin(CompassItemPropertyFunction.class)
public abstract class MixinCompassItemPropertyFunction {
    @ModifyExpressionValue(method = "getAngleFromEntityToPos", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/phys/Vec3;atCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 vs$relativeTarget(final Vec3 center, final Entity entity, final BlockPos pos) {
        final Vec3 target = vs$targetInEntitySpace(entity, pos, center);
        return target == null ? center : target;
    }

    @ModifyExpressionValue(method = "isValidCompassTargetPos", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D"))
    private double vs$targetDistance(final double distance, final Entity entity, final GlobalPos target) {
        final Vec3 center = target.pos().getCenter();
        final Vec3 point = vs$targetInEntitySpace(entity, target.pos(), center);
        if (point == null) return 0.0;
        return point == center ? distance : point.distanceToSqr(entity.position());
    }

    @Unique
    private static @Nullable Vec3 vs$targetInEntitySpace(final Entity entity, final BlockPos pos, final Vec3 center) {
        if (!(entity.level() instanceof ClientLevel level)) return center;
        Vec3 world = VSGameUtilsKt.toWorldRenderCoordinates(level, center);
        if (world == center && VSGameUtilsKt.isBlockInShipyard(level, pos)) {
            final SeamlessChunksManager chunks = SeamlessChunksManager.get();
            final Long id = chunks == null ? null : chunks.distantShipAt(pos);
            if (id == null) return null;
            world = DistantShips.worldPosition(level, id, center);
            if (world == null) return null;
        }
        return VSGameUtilsKt.toShipRenderCoordinates(level, entity.position(), world);
    }
}
