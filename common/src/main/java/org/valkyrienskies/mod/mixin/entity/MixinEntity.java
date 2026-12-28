package org.valkyrienskies.mod.mixin.entity;

import org.valkyrienskies.mod.common.world.RayQuery;
import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toJOML;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBic;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import org.valkyrienskies.core.api.ships.LoadedShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.entity.ShipMountedToData;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.fluid.ShipFluidInteraction;
import org.valkyrienskies.mod.common.util.EntityDragger;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.common.util.ShipBoxOverlap;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;
import org.valkyrienskies.mod.mixinducks.world.level.block.ShipTouchableBlock;
import org.valkyrienskies.mod.util.BugFixUtil;

@Mixin(Entity.class)
public abstract class MixinEntity implements IEntityDraggingInformationProvider {

    @Unique
    private final EntityDraggingInformation draggingInformation = new EntityDraggingInformation();

    @Unique
    private boolean vs$isInSealedArea = false;

    @Redirect(
        method = "pick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"
        )
    )
    public BlockHitResult addShipsToRaycast(final Level receiver, final ClipContext ctx) {
        return RaycastUtilsKt.clipIncludeShips(receiver, ctx);
    }

    @WrapMethod(
        method = "updateFluidOnEyes"
    )
    private void onFluidOnEyes(Operation<Void> original) {
        final Entity entity = (Entity) (Object) this;
        final ShipFluidInteraction.PointSample sample =
            ShipFluidInteraction.samplePoint(this.level, entity.getEyePosition());
        vs$setInSealedArea(sample.insideDomain() && !sample.flooded());
        // Platform fluid-state hooks supply retained liquid while vanilla/Forge own their eye/type bookkeeping.
        original.call();
    }

    @WrapMethod(method = "isInBubbleColumn")
    private boolean onIsInBubbleColumn(Operation<Boolean> original) {
        if (vs$isInSealedArea) return false;
        return original.call();
    }

    @Inject(
        at = @At("TAIL"),
        method = "checkInsideBlocks"
    )
    private void afterCheckInside(final CallbackInfo ci) {
        final AABBd boundingBox = toJOML(getBoundingBox());
        final AABBd temp = new AABBd();
        final boolean airborne = !Entity.class.cast(this).onGround();
        final AABB reach = airborne ? getBoundingBox().inflate(EntityShipCollisionUtils.TOUCHING) : getBoundingBox();
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, reach)) {
            final AABBd reachInShip = toJOML(reach).transform(ship.getShipTransform().getWorldToShipMatrix());
            if (BugFixUtil.shipCollisionBounds(reachInShip, ship.getShipAABB()) == null
                || !EntityShipCollisionUtils.mayShipIntersectLocalAabb(ship, reachInShip)) {
                continue;
            }
            final AABBd inShipBB = boundingBox.transform(ship.getShipTransform().getWorldToShipMatrix(), temp);
            vs$checkInside(ship, inShipBB, reachInShip, airborne);
        }
    }

    /**
     * Tells ship blocks this entity is inside them, or touches them from outside their block space while airborne.
     * Its box in the ship is {@code box}, and {@code reach} holds every block it can touch.
     */
    @Unique
    private void vs$checkInside(final Ship ship, final AABBd box, final AABBd reach, final boolean airborne) {
        final Entity self = Entity.class.cast(this);
        final AABBic blocks = ship.getShipAABB();
        final BlockPos blockPos = BlockPos.containing(Math.max(reach.minX, blocks.minX()),
            Math.max(reach.minY, blocks.minY()), Math.max(reach.minZ, blocks.minZ()));
        final BlockPos blockPos2 = BlockPos.containing(Math.min(reach.maxX, blocks.maxX() - 1),
            Math.min(reach.maxY, blocks.maxY() - 1), Math.min(reach.maxZ, blocks.maxZ() - 1));
        final BoundingBox inside = BoundingBox.fromCorners(
            BlockPos.containing(box.minX + 0.001, box.minY + 0.001, box.minZ + 0.001),
            BlockPos.containing(box.maxX - 0.001, box.maxY - 0.001, box.maxZ - 0.001));
        final BlockPos.MutableBlockPos mutableBlockPos = new BlockPos.MutableBlockPos();
        if (this.level.hasChunksAt(blockPos, blockPos2)) {
            ShipBoxOverlap overlap = null;
            for (int i = blockPos.getX(); i <= blockPos2.getX(); ++i) {
                for (int j = blockPos.getY(); j <= blockPos2.getY(); ++j) {
                    for (int k = blockPos.getZ(); k <= blockPos2.getZ(); ++k) {
                        mutableBlockPos.set(i, j, k);
                        final BlockState blockState = this.level.getBlockState(mutableBlockPos);
                        boolean isInside = inside.isInside(mutableBlockPos);
                        // On a rotated ship box is larger than the entity and can hold blocks it does not touch
                        if (isInside && !blockState.isAir()) {
                            if (overlap == null) overlap = new ShipBoxOverlap(ship, getBoundingBox());
                            isInside = overlap.overlaps(i, j, k, i + 1, j + 1, k + 1);
                        }
                        if (!isInside) {
                            if (airborne && blockState.getBlock() instanceof final ShipTouchableBlock block
                                && EntityShipCollisionUtils.INSTANCE.isTouchingBlock(
                                    self, ship, blockState, mutableBlockPos)) {
                                block.vs$touchedOnShip(blockState, level, mutableBlockPos, self);
                            }
                            continue;
                        }

                        try {
                            blockState.entityInside(this.level, mutableBlockPos, self);
                            this.onInsideBlock(blockState);
                        } catch (final Throwable var12) {
                            final CrashReport crashReport =
                                CrashReport.forThrowable(var12, "Colliding entity with block");
                            final CrashReportCategory crashReportCategory =
                                crashReport.addCategory("Block being collided with");
                            CrashReportCategory.populateBlockDetails(crashReportCategory, this.level, mutableBlockPos,
                                blockState);
                            throw new ReportedException(crashReport);
                        }
                    }
                }
            }
        }
    }

    /**
     * @reason Needed for players to pick blocks correctly when mounted to a ship
     */
    @Inject(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void preGetEyePosition(final float partialTicks, final CallbackInfoReturnable<Vec3> cir) {
        final ShipMountedToData shipMountedToData = VSGameUtilsKt.getShipMountedToData(Entity.class.cast(this), partialTicks);
        if (shipMountedToData == null) {
            //return;
            if (Entity.class.cast(this) instanceof final Player player && player instanceof final IEntityDraggingInformationProvider dragProvider) {
                if (dragProvider.getDraggingInformation().isEntityBeingDraggedByAShip() && dragProvider.getDraggingInformation().getServerRelativePlayerYaw() != null) {
                    final Ship shipDraggedBy = VSGameUtilsKt.getAllShips(level).getById(dragProvider.getDraggingInformation().getLastShipStoodOn());
                    if (shipDraggedBy != null) {
                        final Vec3 localEyePosition = EntityDragger.INSTANCE.serversideEyePosition(player);
                        if (!VSGameUtilsKt.isBlockInShipyard(level, localEyePosition)) {
                            return;
                        }

                        final ShipTransform shipTransform;
                        if (RayQuery.frameTime() != null && shipDraggedBy instanceof ClientShip) {
                            shipTransform = ((ClientShip) shipDraggedBy).getRenderTransform();
                        } else {
                            shipTransform = shipDraggedBy.getShipTransform();
                        }
                        ShipPhysicalPiece piece = dragProvider.getDraggingInformation().getSupportPiece();
                        if (piece != null && RayQuery.frameTime() != null && shipDraggedBy instanceof ClientShip) piece = ShipPieceRenderFrames.rendered(piece);
                        final Vec3 worldEyePosition = VectorConversionsMCKt.toMinecraft(
                            (piece == null ? shipTransform.getShipToWorld() : piece.getShipToWorld()).transformPosition(VectorConversionsMCKt.toJOML(localEyePosition))
                        );
                        cir.setReturnValue(worldEyePosition);
                    }
                }
            }
            return;
        }
        final LoadedShip shipMountedTo = shipMountedToData.getShipMountedTo();

        final ShipTransform shipTransform;
        if (RayQuery.frameTime() != null && shipMountedTo instanceof ClientShip) {
            shipTransform = ((ClientShip) shipMountedTo).getRenderTransform();
        } else {
            shipTransform = shipMountedTo.getTransform();
        }
        final Vector3dc basePos = shipTransform.getShipToWorld()
            .transformPosition(shipMountedToData.getMountPosInShip(), new Vector3d());
        final Vector3dc eyeRelativePos = shipTransform.getShipToWorldRotation().transform(
            new Vector3d(0.0, getEyeHeight(), 0.0)
        );
        final Vec3 newEyePos = VectorConversionsMCKt.toMinecraft(basePos.add(eyeRelativePos, new Vector3d()));
        cir.setReturnValue(newEyePos);
    }

    /**
     * @reason Needed for players to pick blocks correctly when mounted to a ship
     *
     * Needed, because before we only fixed the clientside one.
     */
    @Inject(method = "getEyePosition()Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void preGetEyePositionServer(final CallbackInfoReturnable<Vec3> cir) {
        final ShipMountedToData shipMountedToData = VSGameUtilsKt.getShipMountedToData(Entity.class.cast(this), 1.0f);
        if (shipMountedToData == null) {
            return;
        }
        final LoadedShip shipMountedTo = shipMountedToData.getShipMountedTo();

        final ShipTransform shipTransform = shipMountedTo.getTransform();
        final Vector3dc basePos = shipTransform.getShipToWorldMatrix()
            .transformPosition(shipMountedToData.getMountPosInShip(), new Vector3d());
        final Vector3dc eyeRelativePos = shipTransform.getShipCoordinatesToWorldCoordinatesRotation().transform(
            new Vector3d(0.0, getEyeHeight(), 0.0)
        );
        final Vec3 newEyePos = VectorConversionsMCKt.toMinecraft(basePos.add(eyeRelativePos, new Vector3d()));
        cir.setReturnValue(newEyePos);
    }

    /**
     * @reason Without this and that other mixin, things don't render correctly at high speeds.
     * @see org.valkyrienskies.mod.mixin.client.renderer.MixinEntityRenderer
     */
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void onShouldRender(double d, double e, double f, CallbackInfoReturnable<Boolean> cir) {
        if (RayQuery.frameTime() != null) {
            Entity self = (Entity) (Object) this;
            var pose = RayQuery.visualSeat(self);
            if (pose != null) {
                AABB visual = pose.bounds(self.getBoundingBoxForCulling().move(-self.getX(), -self.getY(), -self.getZ()));
                double distance = org.valkyrienskies.mod.common.util.EntityRenderPosition.seatedCullDistance(
                    visual, new Vec3(d,e,f), self.getBoundingBox().getSize());
                cir.setReturnValue(shouldRenderAtSqrDistance(distance));
            }
            return;
        }
        final ShipMountedToData mountedTo = VSGameUtilsKt.getShipMountedToData(Entity.class.cast(this), RayQuery.frameTime());
        if (mountedTo != null) {
            final LoadedShip ship = mountedTo.getShipMountedTo();
            final ShipTransform shipTransform = ship instanceof ClientShip
                ? ((ClientShip) ship).getRenderTransform()
                : ship.getTransform();
            final Vector3dc renderPosition = shipTransform.getShipToWorld()
                .transformPosition(mountedTo.getMountPosInShip(), new Vector3d());
            Entity self = (Entity) (Object) this;
            AABB local = self.getBoundingBoxForCulling().move(-self.getX(), -self.getY(), -self.getZ());
            double distance = org.valkyrienskies.mod.common.util.EntityRenderPosition.seatedCullDistance(local,
                shipTransform.getShipToWorld(), renderPosition, new Vec3(d,e,f), self.getBoundingBox().getSize());
            cir.setReturnValue(shouldRenderAtSqrDistance(distance));
            return;
        }

        // Standing and carried entities already have the presented position for vanilla's distance check.
    }

    // region shadow functions and fields
    @Shadow
    public Level level;

    @Shadow
    public abstract AABB getBoundingBox();

    @Shadow
    protected abstract void positionRider(Entity passenger, Entity.MoveFunction callback);

    @Shadow
    protected abstract void onInsideBlock(BlockState state);

    @Shadow
    public abstract double getZ();

    @Shadow
    public abstract double getY();

    @Shadow
    public abstract double getX();

    @Shadow
    public abstract float getEyeHeight();

    // endregion

    @Shadow
    public abstract EntityType<?> getType();

    @Shadow
    public abstract boolean shouldRenderAtSqrDistance(double d);

    @Shadow
    public boolean hasImpulse;

    @Shadow
    public abstract void push(double d, double e, double f);

    @Shadow
    public abstract boolean isRemoved();

    @Override
    @NotNull
    public EntityDraggingInformation getDraggingInformation() {
        return draggingInformation;
    }

    @Override
    public boolean vs$shouldDrag() {
        return true;
    }

    @Override
    public boolean vs$isInSealedArea() {
        return vs$isInSealedArea;
    }

    @Override
    public void vs$setInSealedArea(final boolean inSealedArea) {
        this.vs$isInSealedArea = inSealedArea;
    }

    @Override
    public void vs$dragImmediately(Ship ship){
        if(ship == null) return;
        draggingInformation.setLastShipStoodOn(ship.getId());
        draggingInformation.setShouldImpulseMovement(false);
    }
}
