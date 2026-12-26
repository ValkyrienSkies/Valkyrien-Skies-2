package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.mixinducks.world.entity.ShipLocalPassengerTurn;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity")
public abstract class MixinPitchOrientedContraptionEntity extends OrientedContraptionEntity
    implements ShipLocalPassengerTurn {

    public MixinPitchOrientedContraptionEntity(final EntityType<?> type, final Level world) {
        super(type, world);
    }

    @Inject(method = "addPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("RETURN"), require = 0)
    private void vs$faceCannon(final Entity rider, final CallbackInfo ci) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level(), position());
        if (ship == null) return;
        final boolean vertical = pitch != 0.0f && getInitialOrientation().getAxis().isVertical();
        final float localPitch = vertical ? -pitch : rider.getXRot();
        final float localYaw = vertical ? yaw + 180.0f : rider.getYRot();
        final Vector3d look = VectorConversionsMCKt.toJOML(Vec3.directionFromRotation(localPitch, localYaw));
        ship.getTransform().getShipToWorldRotation().transform(look);
        rider.setYRot((float) Math.toDegrees(Math.atan2(-look.x, look.z)));
        rider.setXRot((float) Math.toDegrees(Math.atan2(-look.y, Math.hypot(look.x, look.z))));
        rider.yRotO = rider.getYRot();
        rider.xRotO = rider.getXRot();
    }

    @WrapOperation(
        method = "positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setPos(DDD)V"),
        require = 0
    )
    private void vs$placeRider(final Entity rider, final double x, final double y, final double z,
        final Operation<Void> original, final Entity passenger, final MoveFunction move) {
        if (VSGameUtilsKt.isBlockInShipyard(level(), position())) {
            move.accept(rider, x, y, z);
        } else {
            original.call(rider, x, y, z);
        }
    }
}
