package org.valkyrienskies.mod.mixin.feature.ai.sleep;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

// On stopSleeping from a ship-mounted bed, broadcast a teleport packet immediately so the client gets the new world pose in the same broadcast pass — without it the data-tracker pose-update can race ahead of the position packet, dropping ShipMountedToData and disappearing the entity for one frame.
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntityWakeHandoff {

    @Unique
    private BlockPos vs$shipBed;
    @Unique
    private Vec3 vs$sleptAt;

    @Inject(method = "stopSleeping", at = @At("HEAD"))
    private void vs$captureShipBedWake(final CallbackInfo ci) {
        final LivingEntity self = (LivingEntity) (Object) this;
        this.vs$shipBed = self.getSleepingPos()
            .filter(pos -> VSGameUtilsKt.getShipManagingPos(self.level(), pos) != null)
            .orElse(null);
        this.vs$sleptAt = self.position();
    }

    @Inject(method = "stopSleeping", at = @At("TAIL"))
    private void vs$broadcastWakeTeleport(final CallbackInfo ci) {
        final BlockPos bed = this.vs$shipBed;
        if (bed == null) return;
        this.vs$shipBed = null;
        final LivingEntity self = (LivingEntity) (Object) this;
        if (!self.position().equals(this.vs$sleptAt)) {
            final Vec3 toBed = VSGameUtilsKt.toWorldCoordinates(self.level(), Vec3.atBottomCenterOf(bed)).subtract(self.position());
            self.setYRot((float) Mth.wrapDegrees(Mth.atan2(toBed.z, toBed.x) * Mth.RAD_TO_DEG - 90.0));
        }
        if (!(self.level() instanceof ServerLevel serverLevel)) return;
        serverLevel.getChunkSource().broadcastAndSend(self, new ClientboundTeleportEntityPacket(self));
    }
}
