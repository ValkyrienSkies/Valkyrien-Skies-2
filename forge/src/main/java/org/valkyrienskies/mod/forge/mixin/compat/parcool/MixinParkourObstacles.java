package org.valkyrienskies.mod.forge.mixin.compat.parcool;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalDoubleRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.ShipCollisionQuery;
import org.valkyrienskies.mod.forge.compat.parcool.ShipGrip;

@Pseudo
@Mixin(targets = {
    "com.alrex.parcool.utilities.WorldUtil",
    "com.alrex.parcool.common.action.impl.HangDown",
    "com.alrex.parcool.common.action.impl.Vault",
    "com.alrex.parcool.common.action.impl.PoleClimb"
}, remap = false)
public abstract class MixinParkourObstacles {
    @WrapOperation(method = {"getHangAbleBars", "getCollisionVec"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;"
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;"
            + "Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;", remap = true), require = 0)
    private static Vec3 vs$clipToShip(final Entity entity, final Vec3 motion, final AABB box, final Level level,
        final List<VoxelShape> shapes, final Operation<Vec3> original) {
        if (motion.y > 0 && motion.x == 0 && motion.z == 0) {
            final Vec3 world = original.call(entity, motion, box, level, shapes);
            final ShipCollisionQuery query = EntityShipCollisionUtils.INSTANCE.createShipCollisionQuery(
                entity, box.expandTowards(world), level);
            final double ceiling = query.ceilingHeight(box.minX, box.maxY - 1e-5, box.minZ,
                box.maxX, box.maxY + world.y, box.maxZ);
            return Double.isNaN(ceiling) ? world : new Vec3(0, Math.max(0, ceiling - box.maxY), 0);
        }
        final Vec3 clipped = EntityShipCollisionUtils.INSTANCE.adjustEntityMovementForShipCollisions(
            entity, motion, box, level);
        return original.call(entity, clipped, box, level, shapes);
    }

    @ModifyArg(method = {"getHangableBars", "getHangAbleBars"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/Mth;floor(D)I", ordinal = 1, remap = true), require = 0)
    private static double vs$barHeight(final double y, @Share("barY") final LocalDoubleRef barY) {
        barY.set(y);
        return y;
    }

    @WrapOperation(method = {"getHangableBars", "getHangAbleBars"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)"
            + "Lnet/minecraft/world/level/block/state/BlockState;", remap = true), require = 0)
    private static BlockState vs$barState(final Level level, final BlockPos pos, final Operation<BlockState> original,
        final LivingEntity entity, @Share("barY") final LocalDoubleRef barY) {
        final Vec3 point = new Vec3(entity.getX(), barY.get(), entity.getZ());
        final BlockPos block = ShipGrip.findBlock(level, point, pos);
        final BlockState state = original.call(level, block);
        if (block.equals(pos)) return state;
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, block);
        return ship == null ? state : state.rotate(ShipGrip.barRotation(ship));
    }

    @ModifyExpressionValue(method = "onWorkingTick", at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/common/Parkourability;player()Lnet/minecraft/world/entity/player/Player;"),
        require = 0)
    private Player vs$followPole(final Player player) {
        ShipGrip.follow(player);
        return player;
    }

    @ModifyExpressionValue(method = "checkPole", at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/common/action/InteractingWallDirection;asVec()Lnet/minecraft/world/phys/Vec3;"),
        require = 0)
    private static Vec3 vs$poleDirection(final Vec3 value, @Share("direction") final LocalRef<Vec3> direction) {
        direction.set(value);
        return value;
    }

    @ModifyExpressionValue(method = "checkPole", at = @At(value = "NEW", target = "(III)Lnet/minecraft/core/BlockPos;",
        remap = true), require = 0)
    private static BlockPos vs$pole(final BlockPos pos, @Local(argsOnly = true) final Player player,
        @Share("direction") final LocalRef<Vec3> direction) {
        if (direction.get() == null) return pos;
        final Vec3 point = player.position().add(direction.get().scale(player.getBbWidth() * 0.5 + 0.1)).add(0, 0.1, 0);
        return ShipGrip.findBlock(player.level(), point, pos);
    }
}
