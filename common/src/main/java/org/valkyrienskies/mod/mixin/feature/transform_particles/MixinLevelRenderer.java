package org.valkyrienskies.mod.mixin.feature.transform_particles;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4dc;
import org.valkyrienskies.mod.client.ShipParticlePlacement;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.client.ShipParticleCarry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.mixinducks.client.ParticleDuck;

@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer {

    @Shadow
    private ClientLevel level;

    @Shadow
    @Nullable
    protected abstract Particle addParticleInternal(ParticleOptions parameters, boolean alwaysSpawn,
        boolean canSpawnOnMinimal,
        double x, double y, double z, double velocityX, double velocityY, double velocityZ);

    /**
     * Render particles in-world. The {@link MixinParticle} is not sufficient because this method includes a distance
     * check, but this mixin is also not sufficient because not every particle is spawned using this method.
     */
    @Inject(
        method = "addParticleInternal(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDDDD)Lnet/minecraft/client/particle/Particle;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void spawnParticleInWorld(final ParticleOptions parameters, final boolean alwaysSpawn,
        final boolean canSpawnOnMinimal,
        final double x, final double y, final double z, final double velocityX, final double velocityY,
        final double velocityZ,
        final CallbackInfoReturnable<Particle> cir
    ) {
        if (ShipParticleCarry.active(level)) {
            return;
        }

        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(level, Mth.floor(x) >> 4, Mth.floor(z) >> 4);

        if (ship == null) {
            // vanilla behaviour
            return;
        }

        final var pieces = VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
        final Matrix4dc frame;
        ShipPhysicalPiece piece = null;
        if (!pieces.isEmpty()) {
            piece = ShipParticlePlacement.piece(pieces, x, y, z);
            if (piece == null) {
                cir.setReturnValue(null);
                return;
            }
            frame = piece.getShipToWorld();
        } else {
            frame = ship.getShipToWorld();
        }
        final Vector3d p = frame.transformPosition(new Vector3d(x, y, z));
        final Vector3d v = ShipParticlePlacement.upright(frame, new Vector3d(velocityX, velocityY, velocityZ));
        final Particle particle = addParticleInternal(parameters, alwaysSpawn, canSpawnOnMinimal, p.x, p.y, p.z, v.x, v.y, v.z);
        if (particle != null) {
            ((ParticleDuck) particle).vs$carry(ship, piece);
        }
        cir.setReturnValue(particle);
    }

    @WrapOperation(
        method = "addParticleInternal(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDDDD)Lnet/minecraft/client/particle/Particle;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D")
    )
    private double distanceInWorld(final Vec3 camera, final double x, final double y, final double z,
        final Operation<Double> original) {
        if (!ShipParticleCarry.active(level)) {
            return original.call(camera, x, y, z);
        }
        final Vector3dc d = ShipParticleCarry.offset();
        return original.call(camera, x + d.x(), y + d.y(), z + d.z());
    }
}
