package org.valkyrienskies.mod.mixin.client.renderer;

import org.valkyrienskies.mod.common.world.RayQuery;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.world.SeatHoverBox;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.internal.world.VsiClientShipWorld;
import org.valkyrienskies.mod.client.IVSCamera;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.IShipObjectWorldClientProvider;
import org.valkyrienskies.mod.common.fluid.CameraFluidState;
import org.valkyrienskies.mod.common.entity.ShipMountedToData;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.render.batched.DistantShips;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.common.util.EntityDragger;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.ShipDraggingMath;
import org.valkyrienskies.mod.common.util.WorldMountOffset;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.EntityRenderPosition;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;
import org.valkyrienskies.mod.mixinducks.client.MinecraftDuck;
import org.valkyrienskies.mod.mixinducks.client.player.LocalPlayerDuck;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import org.valkyrienskies.mod.client.LevelViewScopes;
import org.valkyrienskies.mod.client.RiderPresentation;

@Mixin(GameRenderer.class)
public abstract class MixinGameRenderer {

    @Shadow
    @Final
    private Minecraft minecraft;
    // region Mount the camera to the ship
    @Shadow
    @Final
    private Camera mainCamera;

    @Shadow
    protected abstract double getFov(Camera camera, float f, boolean bl);

    @Shadow
    public abstract Matrix4f getProjectionMatrix(double d);

    @Unique private final LevelViewScopes<ClientLevel, RiderPresentation> vs$views = new LevelViewScopes<>();

    @WrapOperation(method = "pick", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;"))
    private net.minecraft.world.phys.EntityHitResult vs$frameEntityQuery(Entity viewer, Vec3 from, Vec3 to,
        net.minecraft.world.phys.AABB bounds, java.util.function.Predicate<Entity> filter, double limit,
        Operation<net.minecraft.world.phys.EntityHitResult> original) {
        return RayQuery.crosshairCall(() -> original.call(viewer, from, to, bounds, filter, limit));
    }

    // Vanilla uses pick's partial tick for the block ray but hard-codes 1 for the entity ray.
    @WrapOperation(method = "pick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getViewVector(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 vs$entityPickDirection(Entity entity, float ignored, Operation<Vec3> original, float partialTick) {
        return original.call(entity, partialTick);
    }

    @WrapOperation(
        method = "pick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;pick(DFZ)Lnet/minecraft/world/phys/HitResult;"
        )
    )
    public HitResult modifyCrosshairTargetBlocks(final Entity receiver, final double maxDistance, final float tickDelta,
        final boolean includeFluids, final Operation<HitResult> pick) {

        HitResult result = pick.call(receiver, maxDistance, tickDelta, includeFluids);
        HitResult noTransform = result instanceof BlockHitResult hit
            ? RaycastUtilsKt.blockHitForUse(minecraft.level, hit) : result;
        ((MinecraftDuck) this.minecraft).vs$setOriginalCrosshairTarget(noTransform);
        return result;
    }

    @WrapOperation(
        method = "pick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D"
        )
    )
    public double correctDistanceChecks(final Vec3 instance, final Vec3 vec3, final Operation<Double> original) {
        if (RayQuery.frameTime() == null) {
            return VSGameUtilsKt.squaredDistanceBetweenInclShips(minecraft.level, instance, vec3, original);
        }
        return original.call(VSGameUtilsKt.toWorldRenderCoordinates(minecraft.level, instance),
            VSGameUtilsKt.toWorldRenderCoordinates(minecraft.level, vec3));
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void vs$onFrameStart(final float tickDelta, final long startTime, final boolean renderLevel,
        final CallbackInfo ci) {
        LodCompat.onFrameStart();
        ShipBatchRenderer.INSTANCE.onFrameStart();
        CameraFluidState.clearFrameCache();
    }

    @Unique
    private void vs$sampleShips(RiderPresentation frame) {
        if (frame != null) {
            float tickDelta = frame.time;
            final VsiClientShipWorld shipWorld = frame.world;
            if (shipWorld == null) {
                return;
            }

            shipWorld.setDirectFromPhysicsRendering(VSGameConfig.CLIENT.getDirectFromPhysicsRendering());
            shipWorld.updateRenderTransforms(tickDelta);
            ShipPieceRenderFrames.beginFrame(tickDelta);
        }
    }

    // Wrap the method itself: portal/alternate views need not arrive through GameRenderer.render.
    @WrapMethod(method = "renderLevel")
    private void vs$presentLevel(float t, long time, PoseStack stack, Operation<Void> render) {
        ClientLevel level = minecraft.level;
        if (level == null) { render.call(t, time, stack); return; }
        vs$views.withView(level, () -> new RiderPresentation(t, ((IShipObjectWorldClientProvider) minecraft).getShipObjectWorld()),
            this::vs$suspendHits, (frame, outer, fresh) -> {
                try {
                    if (frame != outer) vs$sampleShips(frame);
                    if (fresh) vs$prepareRiderRenderPositions(level, frame);
                    RayQuery.frame(frame.time, frame.snapshots.keySet(),
                        () -> render.call(frame.time, time, stack));
                } finally {
                    try { if (fresh) frame.restore(); }
                    finally { if (frame != outer) vs$sampleShips(outer); }
                }
            });
    }

    @Unique
    private Runnable vs$suspendHits() {
        MinecraftDuck hits = (MinecraftDuck) minecraft;
        HitResult priorHit = minecraft.hitResult, priorBlock = hits.vs$getOriginalCrosshairTarget();
        // The owner can supply a remote block (or no hit) and suppress pick, leaving
        // the previous view's independent name-tag target behind.
        Runnable restore = org.valkyrienskies.mod.client.NestedViewHits.enter(priorHit, minecraft.crosshairPickEntity,
            hit -> minecraft.hitResult = hit, entity -> minecraft.crosshairPickEntity = entity);
        return () -> {
            restore.run();
            hits.vs$setOriginalCrosshairTarget(priorBlock);
        };
    }

    @Unique
    private void vs$prepareRiderRenderPositions(ClientLevel clientWorld, RiderPresentation frameState) {
        final var vs$renderPositionSnapshots = frameState.snapshots;
        float tickDelta = frameState.time;
        VsiClientShipWorld shipWorld = frameState.world;
        if (shipWorld != null) {
            // Also update entity last tick positions, so that they interpolate correctly
            for (final Entity entity : clientWorld.entitiesForRendering()) {
                if (vs$renderPositionSnapshots.containsKey(entity) || !EntityDragger.isPresentable(entity)) {
                    continue;
                }
                // The position we want to render [entity] at for this frame
                // This is set when an entity is mounted to a ship, or an entity is being dragged by a ship
                Vector3dc entityShouldBeHere = null;

                // First, try getting the ship the entity is mounted to, if one exists
                final ShipMountedToData shipMountedToData = VSGameUtilsKt.getShipMountedToData(entity, tickDelta);

                if (shipMountedToData != null) {
                    final ClientShip shipMountedTo = (ClientShip) shipMountedToData.getShipMountedTo();
                    // If the entity is mounted to a ship then update their position
                    final Vector3dc passengerPos = shipMountedToData.getMountPosInShip();
                    entityShouldBeHere = shipMountedTo.getRenderTransform().getShipToWorld()
                        .transformPosition(passengerPos, new Vector3d());
                    float seatTurn = (float) ShipDraggingMath.renderYawCorrection(
                        shipMountedTo.getPrevTickTransform().getRotation(), shipMountedTo.getTransform().getRotation(),
                        shipMountedTo.getRenderTransform().getRotation(), 0, true, tickDelta);
                    vs$moveEntityToRenderPosition(entity, entityShouldBeHere);
                    if (entity == minecraft.player) frameState.presentCamera((LocalPlayerDuck) entity);
                    // The seat renderer rotates this parent via its matrix, not its entity fields.
                    final var prev = shipMountedTo.getPrevTickTransform().getRotation();
                    final var now = shipMountedTo.getTransform().getRotation();
                    final float oldHead = entity instanceof LivingEntity living ? living.yHeadRotO : entity.yRotO;
                    float oldBody = WorldMountOffset.seatHeading(entity, prev, WorldMountOffset.heading(entity, 0), oldHead, entity.xRotO);
                    float body = WorldMountOffset.seatHeading(entity, now, WorldMountOffset.heading(entity, 1), entity.getYHeadRot(), entity.getXRot());
                    if (entity == minecraft.player) {
                        body = oldBody = WorldMountOffset.seatHeading(entity, shipMountedTo.getRenderTransform().getRotation(),
                            WorldMountOffset.heading(entity, tickDelta), entity.getYHeadRot(), entity.getXRot());
                    }
                    vs$presentWorldPassengers(entity, tickDelta, seatTurn, net.minecraft.util.Mth.rotLerp(tickDelta, oldBody, body),
                        shipMountedTo.getRenderTransform().getShipToWorld());
                    continue;
                }

                final EntityDraggingInformation entityDraggingInformation =
                    ((IEntityDraggingInformationProvider) entity).getDraggingInformation();
                final Long lastShipStoodOn = entityDraggingInformation.getPresentedDragShip();
                float beforeHeading = WorldMountOffset.heading(entity, tickDelta);
                if (!entity.isPassenger() && lastShipStoodOn != null) {
                    final ClientShip shipObject =
                        VSGameUtilsKt.getShipObjectWorld(clientWorld).getLoadedShips().getById(lastShipStoodOn);
                    final var carried = entityDraggingInformation.getPresentedPiece();
                    if (carried != null) {
                        final var frame = ShipPieceRenderFrames.rendered(carried.getCurrent());
                        entityShouldBeHere = carried.position(new Vector3d(entity.xo, entity.yo, entity.zo),
                            new Vector3d(entity.getX(), entity.getY(), entity.getZ()), frame, tickDelta);
                        vs$renderPositionSnapshots.computeIfAbsent(entity, EntityRenderPosition::capture)
                            .applyYaw(entity, (float) carried.yaw(frame, tickDelta));
                    }
                    final double contact = entityDraggingInformation.getSweptContactTime();
                    if (entityShouldBeHere == null && shipObject != null && !Double.isNaN(contact)) {
                        entityShouldBeHere = tickDelta < contact ? new Vector3d(entity.xo, entity.yo, entity.zo)
                            : shipObject.getRenderTransform().getShipToWorld().transformPosition(
                                shipObject.getTransform().getWorldToShip().transformPosition(new Vector3d(entity.getX(), entity.getY(), entity.getZ())));
                    }
                    if (entityShouldBeHere == null && shipObject != null && shipWorld.getAllShips().getSplitPieces(lastShipStoodOn).isEmpty()) {
                        entityShouldBeHere = ShipDraggingMath.renderPosition(
                            new Vector3d(entity.xo, entity.yo, entity.zo),
                            new Vector3d(entity.getX(), entity.getY(), entity.getZ()),
                            shipObject.getPrevTickTransform().getWorldToShip(),
                            shipObject.getTransform().getWorldToShip(),
                            shipObject.getRenderTransform().getShipToWorld(), tickDelta);
                        final boolean relative = entityDraggingInformation.getUsesShipInterpolation() && !entity.isControlledByLocalInstance();
                        final Double before = entityDraggingInformation.getYawBeforeClientDrag();
                        if (relative || before != null) {
                            float yaw = (float) ShipDraggingMath.renderYawCorrection(
                                shipObject.getPrevTickTransform().getShipToWorldRotation(), shipObject.getTransform().getShipToWorldRotation(),
                                shipObject.getRenderTransform().getShipToWorldRotation(), before == null ? 0 : before, relative, tickDelta);
                            vs$renderPositionSnapshots.computeIfAbsent(entity, EntityRenderPosition::capture).applyYaw(entity, yaw);
                        }
                    }
                }

                if (entityShouldBeHere != null) {
                    vs$moveEntityToRenderPosition(entity, entityShouldBeHere);
                    float heading = WorldMountOffset.heading(entity, tickDelta);
                    vs$presentWorldPassengers(entity, tickDelta, heading - beforeHeading, heading, null);
                }
            }
        }
    }

    @Unique
    private void vs$presentWorldPassengers(Entity vehicle, float partialTick, float parentTurn, float heading, org.joml.Matrix4dc basis) {
        for (Entity rider : vehicle.getPassengers()) {
            WorldMountOffset offset = WorldMountOffset.attachment(vehicle, rider);
            if (offset == null) continue;
            float oldHeading = WorldMountOffset.heading(rider, partialTick);
            Vec3 pos = offset.position(vehicle.position(), heading, partialTick, basis);
            vs$moveEntityToRenderPosition(rider, new Vector3d(pos.x, pos.y, pos.z));
            WorldMountOffset.carryOrientation(vehicle, rider, parentTurn, true);
            float childHeading = WorldMountOffset.heading(rider, partialTick);
            vs$presentWorldPassengers(rider, partialTick, childHeading - oldHeading, childHeading, null);
        }
    }

    @Unique
    private void vs$moveEntityToRenderPosition(final Entity entity, final Vector3dc renderPosition) {
        vs$views.current().snapshots.computeIfAbsent(entity, EntityRenderPosition::capture);
        EntityRenderPosition.setWithoutSectionUpdate(
            entity,
            renderPosition.x(),
            renderPosition.y(),
            renderPosition.z()
        );
        entity.xo = renderPosition.x();
        entity.yo = renderPosition.y();
        entity.zo = renderPosition.z();
        entity.xOld = renderPosition.x();
        entity.yOld = renderPosition.y();
        entity.zOld = renderPosition.z();
    }

    // Vanilla sweeps the viewer's upright box; the mounted eye can be outside it.
    // Change only candidate discovery, not the ray, its range or the winner loop.
    @ModifyArg(method = "pick", index = 3, at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;"))
    private net.minecraft.world.phys.AABB vs$includeFrameEyeRay(Entity viewer, Vec3 from, Vec3 to,
        net.minecraft.world.phys.AABB bounds, java.util.function.Predicate<Entity> filter, double limit) {
        return RayQuery.frameTime() != null ? SeatHoverBox.discoveryBounds(bounds, from, to) : bounds;
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            shift = At.Shift.AFTER
        )
    )
    private void vs$applyMountedCameraRoll(final float partialTicks, final long finishTimeNano,
        final PoseStack matrixStack, final CallbackInfo ci) {
        matrixStack.mulPose(Axis.ZP.rotationDegrees(((IVSCamera) this.mainCamera).getZrot()));
    }

    /**
     * Mount the player's camera to the ship they are mounted on.
     */
    @WrapOperation(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareCullFrustum(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;Lorg/joml/Matrix4f;)V"
        )
    )
    private void setupCameraWithMountedShip(final LevelRenderer instance, final PoseStack ignore, final Vec3 vec3,
        final Matrix4f matrix4f, final Operation<Void> prepareCullFrustum, final float partialTicks,
        final long finishTimeNano, final PoseStack matrixStack) {

        final ClientLevel clientLevel = minecraft.level;
        final Entity player = minecraft.player;
        if (clientLevel == null || player == null) {
            prepareCullFrustum.call(instance, matrixStack, vec3, matrix4f);
            return;
        }

        final ShipMountedToData shipMountedToData = VSGameUtilsKt.getShipMountedToData(player, partialTicks);
        if (shipMountedToData == null) {
            prepareCullFrustum.call(instance, matrixStack, vec3, matrix4f);
            return;
        }

        final Entity playerVehicle = player.getVehicle();
        if (playerVehicle == null && !(player instanceof LivingEntity living && living.isSleeping())) {
            prepareCullFrustum.call(instance, matrixStack, vec3, matrix4f);
            return;
        }

        // Update [matrixStack] to mount the camera to the ship

        final Camera camera = this.mainCamera;
        if (camera == null) {
            prepareCullFrustum.call(instance, matrixStack, vec3, matrix4f);
            return;
        }

        final ClientShip clientShip = (ClientShip) shipMountedToData.getShipMountedTo();

        ((IVSCamera) camera).setupWithShipMounted(
            this.minecraft.level,
            this.minecraft.getCameraEntity() == null ? this.minecraft.player : this.minecraft.getCameraEntity(),
            !this.minecraft.options.getCameraType().isFirstPerson(),
            this.minecraft.options.getCameraType().isMirrored(),
            partialTicks,
            clientShip,
            shipMountedToData.getMountPosInShip()
        );

        // Camera FOV changes based on the position of the camera, so recompute FOV to account for the change of camera
        // position.
        final double fov = this.getFov(camera, partialTicks, true);

        // Use [camera.getPosition()] instead of [vec3] because mounting the player to the ship has changed the camera
        // position.
        prepareCullFrustum.call(instance, matrixStack, camera.getPosition(),
            this.getProjectionMatrix(Math.max(fov, this.minecraft.options.fov().get())));
    }
    // endregion

    @ModifyReturnValue(method = "getDepthFar", at = @At("RETURN"))
    public float includeShipsIn(final float originalDepth) {
        final ClientLevel level = ShipRenderViews.getRenderLevel();
        if (level == null) {
            return originalDepth;
        }
        final Vec3 camera = ShipRenderViews.getCameraPosition();
        final String dimension = VSGameUtilsKt.getDimensionId(level);
        final boolean hasHidden = ShipRenderViews.hasHiddenShips();
        final Integer distLimit = ShipRenderViews.shipRenderDistanceLimitBlocks();
        final double maxShipDistSq = distLimit != null ? (double) distLimit * distLimit : -1.0;
        double maxDistanceSq = (double) originalDepth * originalDepth;
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension())
                || (hasHidden && !ShipRenderViews.shouldRenderShip(ship))) {
                continue;
            }
            final var aabb = ship.getRenderAABB();
            if (maxShipDistSq >= 0.0
                && VSClientGameUtils.distanceToAabbSq(aabb, camera.x, camera.y, camera.z) > maxShipDistSq) {
                continue;
            }
            maxDistanceSq = Math.max(maxDistanceSq,
                VSClientGameUtils.farthestCornerDistanceSq(aabb, camera.x, camera.y, camera.z));
        }
        // Distant ships can be far beyond the render distance, out to the ship render distance.
        maxDistanceSq = Math.max(maxDistanceSq, DistantShips.farthestCornerDistanceSq(camera));
        return (float) Math.sqrt(maxDistanceSq);
    }
}
