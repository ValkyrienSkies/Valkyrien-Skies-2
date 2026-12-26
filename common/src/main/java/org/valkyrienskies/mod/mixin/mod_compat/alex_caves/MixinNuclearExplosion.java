package org.valkyrienskies.mod.mixin.mod_compat.alex_caves;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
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
import org.valkyrienskies.mod.common.util.ShipExplosionForce;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(Entity.class)
public abstract class MixinNuclearExplosion {

    @Unique
    private static final String VS2$ALEX_CAVES_NUKE_CLASS =
        "com.github.alexmodguy.alexscaves.server.entity.item.NuclearExplosionEntity";

    @Unique
    private boolean vs2$forcesApplied = false;

    @Unique
    private void vs2$applyNuclearForces() {
        if (vs2$forcesApplied) {
            return;
        }

        Entity nuke = (Entity) (Object) this;

        if (!nuke.getClass().getName().equals(VS2$ALEX_CAVES_NUKE_CLASS)) {
            return;
        }

        final Level entityLevel = nuke.level();
        if (!(entityLevel instanceof ServerLevel level)) {
            return;
        }

        vs2$forcesApplied = true;

        try {
            // Reflection: call getSize() via method on the entity
            var getSizeMethod = nuke.getClass().getDeclaredMethod("getSize");
            getSizeMethod.setAccessible(true);
            float size = (float) getSizeMethod.invoke(nuke);

            // Calculate radius: chunksAffected * 15, where chunksAffected = ceil(size)
            int chunksAffected = (int) Math.ceil(size);
            float radius = chunksAffected * 15;

            final Vec3 origin = VSGameUtilsKt.toWorldCoordinates(level, nuke.position());
            final double strength = VSGameConfig.SERVER.getExplosionBlastForce() * Math.max(0.1, radius / 4.0);
            final Set<Long> affectedShips = new HashSet<>();
            final int radiusInt = (int) Math.ceil(radius);
            for (int dx = radiusInt; dx >= -radiusInt; dx--) {
                for (int dy = radiusInt; dy >= -radiusInt; dy--) {
                    for (int dz = radiusInt; dz >= -radiusInt; dz--) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        final BlockHitResult result = level.clip(new ClipContext(origin, origin.add(dx, dy, dz),
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, null));
                        if (result.getType() != Type.BLOCK) continue;
                        final BlockPos blockPos = result.getBlockPos();
                        final LoadedServerShip ship = VSGameUtilsKt.getLoadedShipManagingPos(level, blockPos);
                        if (ship == null || affectedShips.contains(ship.getId())) continue;
                        final Vec3 hit = result.getLocation();
                        final Vector3d force = ShipExplosionForce.atWorldHit(origin, hit, radius, strength);
                        if (force == null) continue;
                        affectedShips.add(ship.getId());

                        final Vector3d point = VectorConversionsMCKt.toJOML(hit);
                        final Vector3d modelPos = ship.getWorldToShip().transformPosition(point, new Vector3d());
                        final GameToPhysicsAdapter forces = ValkyrienSkiesMod.getOrCreateGTPA(ship.getChunkClaimDimension());
                        forces.applyWorldForceToModelPos(ship.getId(), force, modelPos);
                        if (VSCoreConfig.SERVER.getSp().getEnableSplitting()) {
                            ValkyrienSkiesMod.splitHandler.split(level, ship.getId(), (ServerShip piece) ->
                                forces.applyWorldForce(piece.getId(), force, point));
                        }
                    }
                }
            }
        } catch (Exception e) {
            // Silently fail if something goes wrong (likely running without Alex Caves mod)
        }
    }

    @Inject(at = @At("HEAD"), method = "tick")
    private void onNuclearTick(final CallbackInfo ci) {
        vs2$applyNuclearForces();
    }
}
