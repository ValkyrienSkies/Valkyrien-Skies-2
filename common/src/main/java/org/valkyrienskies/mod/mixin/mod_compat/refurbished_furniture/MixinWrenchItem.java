package org.valkyrienskies.mod.mixin.mod_compat.refurbished_furniture;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Pseudo
@Mixin(targets = "com.mrcrayfish.furniture.refurbished.item.WrenchItem", remap = false)
public abstract class MixinWrenchItem {

    @WrapOperation(
        method = "performNodeRaycast",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;traverseBlocks("
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Ljava/lang/Object;"
            + "Ljava/util/function/BiFunction;Ljava/util/function/Function;)Ljava/lang/Object;", remap = true),
        require = 0
    )
    private static Object vs$traceNodes(final Vec3 start, final Vec3 end, final Object context,
        final BiFunction<Object, BlockPos, ?> visit, final Function<Object, ?> miss,
        final Operation<Object> original, final Level level) {
        HitResult closest = (HitResult) original.call(start, end, context, visit, miss);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, new AABB(start, end).inflate(0.0625))) {
            final Vec3 from = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), start);
            final Vec3 to = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), end);
            final HitResult hit = (HitResult) original.call(from, to, ship, visit, miss);
            if (hit.getType() != HitResult.Type.MISS && (closest.getType() == HitResult.Type.MISS
                || start.distanceToSqr(hit.getLocation()) < start.distanceToSqr(closest.getLocation()))) {
                closest = hit;
            }
        }
        return closest;
    }

    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;clip("
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/Optional;", remap = true),
        require = 0
    )
    private static Optional<Vec3> vs$clipNode(final AABB box, final Vec3 start, final Vec3 end,
        final Operation<Optional<Vec3>> original, final Level level, final Vec3 eye, final Vec3 target,
        final Object context) {
        if (!(context instanceof Ship ship)) {
            return original.call(box, start, end);
        }
        final Vec3 from = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), start);
        final Vec3 to = VectorConversionsMCKt.transformPosition(ship.getWorldToShip(), end);
        return original.call(box, from, to).map(hit -> VSGameUtilsKt.toWorldCoordinates(ship, hit));
    }
}
