package org.valkyrienskies.mod.mixin.feature.transform_particles;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4dc;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.client.ShipParticleCarry;
import org.valkyrienskies.mod.client.ShipParticlePlacement;
import org.valkyrienskies.mod.client.ShipParticleState;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import org.valkyrienskies.mod.common.util.ShipDraggingMath;
import org.valkyrienskies.mod.mixinducks.client.ParticleDuck;

@Mixin(Particle.class)
public abstract class MixinParticle implements ParticleDuck {

    @Shadow
    public abstract void setPos(double x, double y, double z);

    @Shadow
    public abstract void remove();

    @Shadow
    protected boolean removed;

    @Shadow
    protected float friction;

    @Shadow
    @Final
    protected ClientLevel level;

    @Shadow
    protected double x;

    @Shadow
    protected double y;

    @Shadow
    protected double z;

    @Shadow
    protected double xd;

    @Shadow
    protected double yd;

    @Shadow
    protected double zd;

    @Shadow
    protected double xo;

    @Shadow
    protected double yo;

    @Shadow
    protected double zo;

    @Unique
    private ClientShip vs$spawnShip;

    @Unique
    private ShipPhysicalPiece vs$spawnPiece;

    @Unique
    private static final Vector3d vs$point = new Vector3d();

    @Unique
    private ShipParticleState vs$state;

    @Unique
    private boolean vs$moved;

    @Unique
    private boolean vs$friction;

    /**
     * See also {@link MixinLevelRenderer}
     */
    @Inject(
        method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDD)V",
        at = @At("TAIL")
    )
    public void checkShipCoords(final ClientLevel world, final double x, final double y, final double z,
        final CallbackInfo ci) {
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(world, Mth.floor(x) >> 4, Mth.floor(z) >> 4);
        if (ship == null) {
            return;
        }
        final var pieces = VSGameUtilsKt.getAllShips(world).getSplitPieces(ship.getId());
        ShipPhysicalPiece piece = null;
        if (!pieces.isEmpty()) {
            piece = ShipParticlePlacement.piece(pieces, x, y, z);
            if (piece == null) {
                remove();
                return;
            }
        }
        final Vector3d p = vs$frame(ship, piece).transformPosition(new Vector3d(x, y, z));
        this.setPos(p.x, p.y, p.z);
        this.xo = p.x;
        this.yo = p.y;
        this.zo = p.z;
        vs$spawnShip = ship;
        vs$spawnPiece = piece;
    }

    /**
     * See also {@link MixinLevelRenderer}
     */
    @Inject(
        method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDDDDD)V",
        at = @At("TAIL")
    )
    public void checkShipPosAndVelocity(final ClientLevel world, final double x, final double y, final double z,
        final double velocityX,
        final double velocityY, final double velocityZ, final CallbackInfo ci) {
        if (vs$spawnShip == null) {
            return;
        }
        final Vector3d v = ShipParticlePlacement.upright(vs$frame(vs$spawnShip, vs$spawnPiece), new Vector3d(this.xd, this.yd, this.zd));
        this.xd = v.x;
        this.yd = v.y;
        this.zd = v.z;
    }

    @Unique
    private static Matrix4dc vs$frame(final ClientShip ship, final ShipPhysicalPiece piece) {
        return piece != null ? piece.getShipToWorld() : ship.getShipToWorld();
    }

    @Override
    public void vs$carry(final ClientShip ship, final ShipPhysicalPiece piece) {
        final ShipParticleState s = new ShipParticleState(ship, piece);
        final Matrix4dc toShip = piece != null ? piece.getWorldToShip() : ship.getWorldToShip();
        toShip.transformPosition(s.onShipOld.set(xo, yo, zo));
        toShip.transformPosition(s.onShip.set(x, y, z));
        s.spawnOnShip.set(s.onShip);
        ShipParticlePlacement.velocity(ship, piece, s.onShip, s.velocity);
        vs$state = s;
    }

    @Override
    public void vs$onAdded() {
        if (vs$spawnShip != null) {
            vs$carry(vs$spawnShip, vs$spawnPiece);
            vs$spawnShip = null;
            vs$spawnPiece = null;
        } else if (ShipParticleCarry.active(level)) {
            // Built in a carried particle's tick, in its coordinates
            final Vector3dc d = ShipParticleCarry.offset();
            this.setPos(x + d.x(), y + d.y(), z + d.z());
            this.xo += d.x();
            this.yo += d.y();
            this.zo += d.z();
            vs$carry(ShipParticleCarry.ship, ShipParticleCarry.state.piece);
        }
    }

    @Override
    public boolean vs$carried() {
        return vs$state != null;
    }

    @Unique
    private void vs$release() {
        this.xd += vs$state.velocity.x;
        this.yd += vs$state.velocity.y;
        this.zd += vs$state.velocity.z;
        vs$state = null;
    }

    @Override
    public void vs$tickStart() {
        final ShipParticleState s = vs$state;
        final ClientShip ship = VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips().getById(s.shipId);
        if (ship == null) {
            vs$release();
            return;
        }
        s.piece = ShipParticlePlacement.pieceAt(level, ship, s.spawnOnShip, s.onShip, x, y, z);
        final Matrix4dc toWorld = vs$frame(ship, s.piece);
        // Carried since its last tick
        final Vector3d now = toWorld.transformPosition(vs$point.set(s.onShip));
        final double dx = now.x - x, dy = now.y - y, dz = now.z - z;
        final Vector3d u = ShipParticlePlacement.velocity(ship, s.piece, s.onShip, vs$point);
        if (vs$moved) {
            // Inertia: it keeps its world velocity when the ship's changes, drift included
            final double ux = u.x - s.velocity.x, uy = u.y - s.velocity.y, uz = u.z - s.velocity.z;
            this.xd -= ux;
            this.yd -= uy;
            this.zd -= uz;
            s.windDriftX -= ux;
            s.windDriftZ -= uz;
        }
        s.velocity.set(u);
        final Matrix4dc toShip = s.piece != null ? s.piece.getWorldToShip() : ship.getWorldToShip();
        s.air.set(s.velocity).mul(-ShipParticlePlacement.openAir(level, ship, toShip, s.onShip, s.velocity));
        s.lastOffset.set(s.offset);
        s.offset.add(dx, dy, dz);
        this.setPos(x - s.lastOffset.x, y - s.lastOffset.y, z - s.lastOffset.z);
        this.xo -= s.lastOffset.x;
        this.yo -= s.lastOffset.y;
        this.zo -= s.lastOffset.z;
        s.tickStart.set(x, y, z);
        s.landed = false;
        ShipParticleCarry.level = level;
        ShipParticleCarry.thread = Thread.currentThread();
        ShipParticleCarry.state = s;
        ShipParticleCarry.ship = ship;
        ShipParticleCarry.toWorld = toWorld;
        ShipParticleCarry.toShip = toShip;
        vs$moved = false;
        vs$friction = false;
    }

    @Override
    public void vs$tickEnd() {
        final ShipParticleState s = vs$state;
        if (vs$moved && !vs$friction && !removed) {
            final double ax = (1.0 - 0.98) * (s.air.x - s.windDriftX), az = (1.0 - 0.98) * (s.air.z - s.windDriftZ);
            s.windDriftX += ax;
            s.windDriftZ += az;
            this.xd += ax;
            this.zd += az;
        }
        ShipParticleCarry.level = null;
        ShipParticleCarry.toShip.transformDirection(vs$point.set(x, y, z).sub(s.tickStart));
        s.onShipOld.set(s.onShip);
        s.onShip.add(vs$point);
        this.setPos(x + s.offset.x, y + s.offset.y, z + s.offset.z);
        this.xo += s.lastOffset.x;
        this.yo += s.lastOffset.y;
        this.zo += s.lastOffset.z;
        if (s.landed && !removed) {
            vs$release();
            // On another ship's deck it rides with that ship
            final ClientShip under = ShipParticlePlacement.shipUnder(level, ShipParticleCarry.ship, x, y, z);
            if (under != null) {
                under.getWorldToShip().transformPosition(vs$point.set(x, y, z));
                vs$carry(under, ShipParticlePlacement.pieceAt(level, under, vs$point, vs$point, x, y, z));
                this.xd -= vs$state.velocity.x;
                this.yd -= vs$state.velocity.y;
                this.zd -= vs$state.velocity.z;
                vs$state.windDriftX = -vs$state.velocity.x;
                vs$state.windDriftZ = -vs$state.velocity.z;
            }
        }
    }

    @Override
    public void vs$drawStart(final float partialTick) {
        final ShipParticleState s = vs$state;
        s.savedPos.set(x, y, z);
        s.savedOld.set(xo, yo, zo);
        final ClientShip ship = VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips().getById(s.shipId);
        if (ship == null) {
            return;
        }
        final ShipPhysicalPiece piece = s.piece == null ? null : ShipParticlePlacement.pieceAt(
            level, ship, s.spawnOnShip, s.onShip, x, y, z);
        final Matrix4dc frame = piece != null ? ShipPieceRenderFrames.rendered(piece).getShipToWorld()
            : ship.getRenderTransform().getShipToWorld();
        final Vector3d at = frame.transformPosition(s.onShipOld.lerp(s.onShip, partialTick, vs$point));
        this.xo = this.x = at.x;
        this.yo = this.y = at.y;
        this.zo = this.z = at.z;
    }

    @Override
    public void vs$drawEnd() {
        final ShipParticleState s = vs$state;
        this.x = s.savedPos.x;
        this.y = s.savedPos.y;
        this.z = s.savedPos.z;
        this.xo = s.savedOld.x;
        this.yo = s.savedOld.y;
        this.zo = s.savedOld.z;
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 collideWhereCarried(final Entity entity, final Vec3 movement, final AABB box, final Level world,
        final List<VoxelShape> hits, final Operation<Vec3> original) {
        if (vs$state == null || !ShipParticleCarry.active(level)) {
            return original.call(entity, movement, box, world, hits);
        }
        final ShipParticleState s = vs$state;
        final AABB placed = ShipParticleCarry.boxInWorld(box);
        final Vector3d step = ShipParticleCarry.toShip.transformDirection(new Vector3d(movement.x, movement.y, movement.z));
        final AABB onHull = box.move(s.onShip.x - s.tickStart.x, s.onShip.y - s.tickStart.y, s.onShip.z - s.tickStart.z);
        Vec3 onShip = new Vec3(step.x, step.y, step.z);
        if (ShipParticleCarry.inShipCollisionRange(placed) && ShipParticleCarry.nearHull(onHull.expandTowards(onShip))) {
            final Vec3 toCollide = onShip;
            onShip = ShipParticleCarry.collideAtRealPosition(true, () -> original.call(entity, toCollide, onHull, world, hits));
        }
        final Vector3d back = ShipParticleCarry.toWorld.transformDirection(new Vector3d(onShip.x, onShip.y, onShip.z));
        // Particle.move zeroes velocity on any axis whose movement came back changed, as from a collision.
        // The ship round trip changes the movement slightly by rounding, so those tiny changes are undone first.
        final Vec3 asked = new Vec3(vs$unchanged(back.x, movement.x), vs$unchanged(back.y, movement.y),
            vs$unchanged(back.z, movement.z));
        final Vec3 moved = ShipParticleCarry.collideAtRealPosition(false, () -> original.call(entity, asked, placed, world, hits));
        s.landed |= ShipDraggingMath.landedOnWorld(new Vector3d(asked.x, asked.y, asked.z), new Vector3d(moved.x, moved.y, moved.z));
        return moved;
    }

    @Unique
    private static double vs$unchanged(final double moved, final double asked) {
        return Math.abs(moved - asked) < 1e-7 ? asked : moved;
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void movedByVelocity(final double dx, final double dy, final double dz, final CallbackInfo ci) {
        vs$moved = true;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void dragTowardAir(final CallbackInfo ci) {
        vs$friction = true;
        if (vs$state == null || !ShipParticleCarry.active(level) || removed) {
            return;
        }
        this.xd += (1.0 - friction) * vs$state.air.x;
        this.yd += (1.0 - friction) * vs$state.air.y;
        this.zd += (1.0 - friction) * vs$state.air.z;
    }
}
