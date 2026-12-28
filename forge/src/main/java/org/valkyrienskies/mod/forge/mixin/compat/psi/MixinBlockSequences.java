package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Slice;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = {
    "vazkii.psi.common.spell.trick.block.PieceTrickBreakInSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickCollapseBlockSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickConjureBlockSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickMoveBlockSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickPlaceInSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickSmeltBlockSequence",
    "vazkii.psi.common.spell.trick.block.PieceTrickTillSequence"
}, remap = false)
public abstract class MixinBlockSequences {
    @ModifyReceiver(method = "execute",
        slice = @Slice(to = @At(value = "INVOKE", ordinal = 0,
            target = "Lvazkii/psi/api/internal/Vector3;toVec3D()Lnet/minecraft/world/phys/Vec3;")),
        at = @At(value = "INVOKE", target = "Lvazkii/psi/api/internal/Vector3;copy()Lvazkii/psi/api/internal/Vector3;"),
        require = 0)
    @Coerce
    private Object vs$sequenceDirection(@Coerce final Object direction, @Share("view") final LocalRef<Vec3> view) {
        view.set(((ShipSpellContext.AxialLook) direction).vs$getView());
        return direction;
    }

    @WrapOperation(method = "execute", at = @At(value = "INVOKE",
        target = "Lvazkii/psi/api/internal/MathHelper;getBlocksAlongRay(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;I)Ljava/util/LinkedHashSet;"),
        require = 0)
    private LinkedHashSet<BlockPos> vs$sequenceRay(final Vec3 start, final Vec3 end, final int count,
        final Operation<LinkedHashSet<BlockPos>> original, @Coerce final Object context,
        @Share("view") final LocalRef<Vec3> view) {
        final Vec3 look = view.get();
        if (look == null) return original.call(start, end, count);

        final Ship ship = VSGameUtilsKt.getShipManagingPos(((ShipSpellContext) context).vs$getFocalPoint().level(), start);
        if (ship == null) return original.call(start, end, count);

        final Vector3d local = ship.getWorldToShip().transformDirection(new Vector3d(look.x, look.y, look.z));
        final Direction axis = Direction.getNearest(local.x, local.y, local.z);
        return original.call(start, start.relative(axis, count), count);
    }
}
