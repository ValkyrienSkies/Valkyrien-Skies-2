package org.valkyrienskies.mod.mixin.feature.explosions;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.impl.config.VSCoreConfig;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.GameToPhysicsAdapter;
import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;
import org.valkyrienskies.mod.mixinducks.feature.explosions.ShipExplosion;

@Mixin(Explosion.class)
public abstract class MixinExplosion implements ShipExplosion {

    @Shadow
    @Final
    private Level level;
    @Shadow
    @Final
    @Mutable
    private double x;

    @Shadow
    @Final
    @Mutable
    private double y;
    @Shadow
    @Final
    @Mutable
    private double z;
    @Shadow
    @Final
    @Mutable
    private float radius;

    @Unique
    private ExplosionBlockLookup vs2$blocks;

    @Override
    public ExplosionBlockLookup vs$explosionBlocks() {
        return new ExplosionBlockLookup(level, x, y, z, radius);
    }

    @Inject(method = "explode", at = @At("HEAD"))
    private void vs2$cacheIntersectingShips(final CallbackInfo ci) {
        vs2$blocks = vs$explosionBlocks();
    }

    @WrapOperation(
        method = "explode",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/core/BlockPos;containing(DDD)Lnet/minecraft/core/BlockPos;"
        )
    )
    private BlockPos vs2$frameAwareBlockPos(final double wx, final double wy, final double wz,
                                            final Operation<BlockPos> operation) {
        final BlockPos pos = vs2$blocks.shipBlock(wx, wy, wz);
        return pos != null ? pos : operation.call(wx, wy, wz);
    }

    @Inject(method = "explode", at = @At("TAIL"))
    private void vs2$afterExplode(final CallbackInfo ci) {
        vs2$blocks = null;
        vs$applyBlastForce();
    }

    @Override
    public void vs$applyBlastForce() {
        if (this.level.isClientSide) {
            return;
        }
        final Vec3 origin = VSGameUtilsKt.toWorldCoordinates(this.level, new Vec3(this.x, this.y, this.z));
        final int radius = (int) Math.ceil(this.radius);
        final double blastForce = VSGameConfig.SERVER.getExplosionBlastForce();
        final int rayCount = (2 * radius + 1) * (2 * radius + 1) * (2 * radius + 1) - 1;
        final double rayDensityCorrection = 728.0 / rayCount;
        final double powerMult = Math.pow(this.radius / 4.0, 2.0) * rayDensityCorrection;
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (x == 0 && y == 0 && z == 0) {
                        continue;
                    }
                    final BlockHitResult result = this.level.clip(new ClipContext(
                        origin,
                        origin.add(x, y, z),
                        ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,
                        null));
                    if (result.getType() != Type.BLOCK) {
                        continue;
                    }
                    final LoadedServerShip ship =
                        VSGameUtilsKt.getLoadedShipManagingPos((ServerLevel) this.level, result.getBlockPos());
                    if (ship == null) {
                        continue;
                    }

                    // clipIncludeShips back-projects ship hits to world coordinates here.
                    final Vec3 hitWorld = result.getLocation();
                    final double dx = hitWorld.x - origin.x;
                    final double dy = hitWorld.y - origin.y;
                    final double dz = hitWorld.z - origin.z;
                    final double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (distance < 1.0e-9 || distance >= this.radius * 2.0) {
                        continue;
                    }
                    // Vanilla's entity knockback falloff: linear from 1.0 at center to 0.0 at 2*radius.
                    final double distanceMult = 1.0 - distance / (this.radius * 2.0);
                    final double scale = blastForce * powerMult * distanceMult / distance;
                    final Vector3d forceInWorld = new Vector3d(dx * scale, dy * scale, dz * scale);
                    if (!forceInWorld.isFinite()) {
                        continue;
                    }
                    final Vector3d posInWorld = new Vector3d(hitWorld.x, hitWorld.y, hitWorld.z);

                    final GameToPhysicsAdapter forceApplier =
                        ValkyrienSkiesMod.getOrCreateGTPA(ship.getChunkClaimDimension());
                    forceApplier.applyWorldForce(ship.getId(), forceInWorld, posInWorld);

                    if (VSCoreConfig.SERVER.getSp().getEnableSplitting()) {
                        // custom split logic for TNT specifically
                        ValkyrienSkiesMod.splitHandler.split(this.level, ship.getId(), (ServerShip split) ->
                            forceApplier.applyWorldForce(split.getId(), forceInWorld, posInWorld));
                    }
                }
            }
        }
    }

    @WrapOperation(
        method = "getSeenPercent",
        at = @At(
            value = "NEW",
            target = "Lnet/minecraft/world/level/ClipContext;"
        )
    )
    private static ClipContext getSeenPercent$ClipContext$new(
        Vec3 from,
        Vec3 to,
        final ClipContext.Block blockClip,
        final ClipContext.Fluid fluidClip,
        final Entity source,
        final Operation<ClipContext> operation
    ) {
        if (source != null) {
            final Level level = source.level();
            from = VSGameUtilsKt.toWorldCoordinates(level, from);
            to = VSGameUtilsKt.toWorldCoordinates(level, to);
        }
        return operation.call(from, to, blockClip, fluidClip, source);
    }
}
