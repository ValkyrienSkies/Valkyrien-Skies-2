package org.valkyrienskies.mod.mixin.feature.ship_walk_animation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.EntityDragger;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.mixinducks.client.ShipWalkAnimationDuck;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity implements ShipWalkAnimationDuck {
    @Shadow
    protected abstract void updateWalkAnimation(float distance);

    @Shadow
    protected abstract float tickHeadTurn(float yaw, float step);

    @Inject(method = "calculateEntityAnimation", at = @At("HEAD"), cancellable = true)
    private void vs$deferShipWalkAnimation(final boolean includeVertical, final CallbackInfo ci) {
        if (vs$followsShipInterpolation()) {
            // LivingEntity.calculateEntityAnimation runs during the entity tick (for example,
            // RemotePlayer.tick calls it after super.tick). VS applies the replacement position
            // interpolation later, in Minecraft.tick's tail, so measuring displacement here
            // would miss the entity's walk across the deck.
            ((IEntityDraggingInformationProvider) this).getDraggingInformation().setPendingWalkAnimation(includeVertical);
            ci.cancel();
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/LivingEntity;tickHeadTurn(FF)F"))
    private float vs$deferShipBodyRotation(final LivingEntity self, final float yaw, final float step,
        final Operation<Float> original) {
        if (!vs$followsShipInterpolation()) return original.call(self, yaw, step);
        ((IEntityDraggingInformationProvider) self).getDraggingInformation().setPendingBodyRotation(true);
        return step;
    }

    private boolean vs$followsShipInterpolation() {
        final LivingEntity self = (LivingEntity) (Object) this;
        final EntityDraggingInformation info = ((IEntityDraggingInformationProvider) self).getDraggingInformation();
        return info.getUsesShipInterpolation() && info.isEntityBeingDraggedByAShip()
            && !self.isControlledByLocalInstance() && EntityDragger.isDraggable(self);
    }

    @Override
    public void vs$updateShipWalkAnimation(final float distance) {
        updateWalkAnimation(distance);
    }

    @Override
    public void vs$updateShipBodyRotation(final double dx, final double dz) {
        final LivingEntity self = (LivingEntity) (Object) this;
        float yaw = self.yBodyRot;
        if (dx * dx + dz * dz > 0.0025f) {
            final float walk = (float) Mth.atan2(dz, dx) * Mth.RAD_TO_DEG - 90.0f;
            final float off = Mth.abs(Mth.wrapDegrees(self.getYRot()) - walk);
            yaw = 95.0f < off && off < 265.0f ? walk - 180.0f : walk;
        }
        if (self.attackAnim > 0.0f) yaw = self.getYRot();
        final double xo = self.xo, zo = self.zo;
        self.xo = self.getX() - dx;
        self.zo = self.getZ() - dz;
        tickHeadTurn(yaw, 0.0f);
        self.xo = xo;
        self.zo = zo;
    }
}
