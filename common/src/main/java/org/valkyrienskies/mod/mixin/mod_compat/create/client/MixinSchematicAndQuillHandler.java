package org.valkyrienskies.mod.mixin.mod_compat.create.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.schematics.client.SchematicAndQuillHandler;
import com.simibubi.create.foundation.utility.RaycastHelper.PredicateTraceResult;
import java.util.function.Predicate;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(SchematicAndQuillHandler.class)
public class MixinSchematicAndQuillHandler {

    /**
     * Intercepts the check for whether the player camera is inside the aabb
     */
    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;contains(Lnet/minecraft/world/phys/Vec3;)Z")
    )
    private static boolean wrapContains(
        AABB instance,
        Vec3 arg,
        Operation<Boolean> original,
        @Local(name = "player") LocalPlayer player
    ) {
        boolean returnValue = original.call(instance, arg);
        // Try transforming to ship
        if (!returnValue) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(player.level(), instance.getCenter());
            if (ship != null) {
                Vector3d newPos = ship.getWorldToShip().transformPosition(VectorConversionsMCKt.toJOML(arg));
                return instance.contains(newPos.x, newPos.y, newPos.z);
            }
        }
        return returnValue;
    }

    /**
     * Intercepts the raycast lambda that finds which side of the aabb they are looking at,
     * so that if the AABB is in a shipyard, the position checking against it is transformed
     * to that shipyard.
     */
    @WrapOperation(
        method = "tick",
        at = @At(
            value = "INVOKE",
            target = "Lcom/simibubi/create/foundation/utility/RaycastHelper;rayTraceUntil(Lnet/minecraft/world/entity/player/Player;DLjava/util/function/Predicate;)Lcom/simibubi/create/foundation/utility/RaycastHelper$PredicateTraceResult;"
        ),
        remap = false
    )
    private PredicateTraceResult modifyPredicate(
        Player player, double range, Predicate<BlockPos> predicate, Operation<PredicateTraceResult> original,
        @Local(name = "inside") boolean inside, @Local(name = "bb") AABB bb
    ) {
        Ship ship = VSGameUtilsKt.getShipManagingPos(player.level(), bb.getCenter());
        if (ship != null) {
            predicate = (pos) -> {
                Vector3d newPos = ship.getWorldToShip().transformPosition(VectorConversionsMCKt.toJOML(pos.getCenter()));
                return inside ^ bb.contains(newPos.x, newPos.y, newPos.z);
            };
        }
        return original.call(player, range, predicate);
    }
}
