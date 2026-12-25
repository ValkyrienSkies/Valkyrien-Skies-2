package org.valkyrienskies.mod.mixin.client;

import org.valkyrienskies.mod.common.fluid.ClientFluidTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import org.valkyrienskies.mod.common.world.MappedEntityHit;
import org.valkyrienskies.mod.common.fluid.ExteriorFluidFog;
import org.valkyrienskies.mod.common.fluid.FluidParcelRenderer;
import org.valkyrienskies.mod.common.fluid.RetainedFluidRenderer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.valkyrienskies.mod.common.fluid.CameraFluidState;
import org.valkyrienskies.mod.mixinducks.client.player.LocalPlayerDuck;
import net.minecraft.client.multiplayer.ClientLevel;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.internal.world.VsiClientShipWorld;
import org.valkyrienskies.core.internal.world.VsiPipeline;
import org.valkyrienskies.mod.client.debug.ShipDebugRenderer;
import org.valkyrienskies.mod.client.network.VsNetworkClient;
import org.valkyrienskies.mod.common.IShipObjectWorldClientCreator;
import org.valkyrienskies.mod.common.IShipObjectWorldClientProvider;
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.assembly.SeamlessChunksManager;
import org.valkyrienskies.mod.common.fluid.FloodedFluidClientCache;
import org.valkyrienskies.mod.common.fluid.FluidOcclusionRenderer;
import org.valkyrienskies.mod.common.fluid.FluidTopologyClientCache;
import org.valkyrienskies.mod.common.fluid.ShipFluidInteraction;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.common.render.batched.DistantShips;
import org.valkyrienskies.mod.common.util.EntityDragger;
import org.valkyrienskies.mod.common.networking.ClientShipMovement;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.mixinducks.client.MinecraftDuck;
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck;

@Mixin(Minecraft.class)
public abstract class MixinMinecraft
    implements MinecraftDuck, IShipObjectWorldClientProvider, IShipObjectWorldClientCreator {

    @Unique
    private static final Logger log = LogManager.getLogger("VS2 MixinMinecraft");
    @Unique
    private static long lastLog = System.currentTimeMillis();

    @Shadow
    private boolean pause;

    @Shadow
    @Nullable
    public abstract IntegratedServer getSingleplayerServer();

    @Shadow
    public ClientLevel level;

    @Unique
    private HitResult originalCrosshairTarget;

    @Override
    public void vs$setOriginalCrosshairTarget(final HitResult originalCrosshairTarget) {
        this.originalCrosshairTarget = originalCrosshairTarget;
    }

    @Override
    public HitResult vs$getOriginalCrosshairTarget() {
        return originalCrosshairTarget;
    }

    @WrapOperation(method = "startUseItem", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;interactAt(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/EntityHitResult;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult vs$interactAt(MultiPlayerGameMode mode, Player player, Entity target, EntityHitResult hit,
        InteractionHand hand, Operation<InteractionResult> original) {
        // Vanilla subtracts target.position() to generate the packet. Supply the hit in that same space.
        if (hit instanceof MappedEntityHit mapped) hit = new EntityHitResult(target, target.position().add(mapped.getRelative()));
        return original.call(mode, player, target, hit, hand);
    }

    // Refresh tick eyes/aim before vanilla computes the no-presentation fallback.
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/GameRenderer;pick(F)V"))
    private void vs$tickPick(GameRenderer renderer, float partialTick, Operation<Void> pick) {
        if (player != null) ((LocalPlayerDuck) player).vs$updateMountedCameraRotation(false);
        pick.call(renderer, partialTick);
    }

    @Unique
    private VsiClientShipWorld shipObjectWorld = null;

    @WrapOperation(
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"
        ),
        method = "startUseItem"
    )
    private InteractionResult useOriginalCrosshairForBlockPlacement(final MultiPlayerGameMode instance,
        final LocalPlayer localPlayer, final InteractionHand interactionHand,
        final BlockHitResult blockHitResult, final Operation<InteractionResult> useItemOn) {

        return useItemOn.call(instance, localPlayer, interactionHand,
            RaycastUtilsKt.blockHitForUse(localPlayer.clientLevel, blockHitResult, true));
    }

    @NotNull
    @Override
    public VsiClientShipWorld getShipObjectWorld() {
        final VsiClientShipWorld shipObjectWorldCopy = shipObjectWorld;

        if (shipObjectWorldCopy == null) {
            if (level != null && lastLog + 5000 < System.currentTimeMillis()) {
                lastLog = System.currentTimeMillis();
                log.warn("Requested getShipObjectWorld() but failed returning dummy world",
                    new IllegalStateException("shipObjectWorld is null"));
            }

            return ValkyrienSkiesMod.getVsCore().getDummyShipWorldClient();
        }

        return shipObjectWorldCopy;
    }

    @Shadow
    public abstract ClientPacketListener getConnection();

    @Shadow
    @Nullable
    public LocalPlayer player;

    @Inject(
        method = "runTick",
        at = @At("HEAD")
    )
    private void vs$drainDeferredShipChunksBeforeFlywheelFrame(final boolean pauseOnly, final CallbackInfo ci) {
        ShipRenderConfig.update(level);
        if (LoadedMods.getFlywheel() != FlywheelVersion.V1 || level == null) {
            return;
        }
        final ClientPacketListener connection = getConnection();
        if (connection == null || connection.getLevel() != level) {
            return;
        }
        final SeamlessChunksManager manager = SeamlessChunksManager.get();
        if (manager == null) {
            return;
        }
        manager.drainDeferredBatch();
        if (!level.isLightUpdateQueueEmpty()) {
            level.pollLightUpdates();
        }
    }

    @Inject(
        method = "tick",
        at = @At("TAIL")
    )
    public void postTick(final CallbackInfo ci) {
        // Tick the ship world and then drag entities
        if (!pause && shipObjectWorld != null && level != null && getConnection() != null) {
            shipObjectWorld.tickNetworking(getConnection().getConnection().getRemoteAddress());
            shipObjectWorld.postTick();
            ShipPieceRenderFrames.tick(level);
            ShipFluidInteraction.prune(shipObjectWorld);
            FloodedFluidClientCache.prune(shipObjectWorld);
            FluidTopologyClientCache.prune(shipObjectWorld);
            FluidOcclusionRenderer.prune(shipObjectWorld);
            CameraFluidState.clearFrameCache();
            ClientShipMovement.INSTANCE.tick();
            EntityDragger.INSTANCE.dragEntitiesWithShips(level.entitiesForRendering(), false);
            EntityDragger.INSTANCE.sweepEntitiesFromShips(level);
            if(player != null && level.isClientSide) ((PlayerKnownShipsDuck)player).vs_flushKnownShips();
            DistantShips.tick((Minecraft) (Object) this);
        }
        VsNetworkClient.flush();
    }

    @Inject(
        method = "runTick",
        at = @At(value = "TAIL")
    )
    public void setGamePause(final boolean pauseOnly, final CallbackInfo ci) {
        final IShipObjectWorldServerProvider provider = (IShipObjectWorldServerProvider) getSingleplayerServer();
        if (provider != null) {
            final VsiPipeline pipeline = provider.getVsPipeline();
            if (pipeline != null) {
                pipeline.setArePhysicsRunning(!this.pause);
            }
        }
    }

    @Override
    public void createShipObjectWorldClient() {
        if (shipObjectWorld != null) {
            vs$clearShipWorld();
        }
        shipObjectWorld = ValkyrienSkiesMod
            .getVsCoreClient()
            .newShipWorldClient();
    }

    @Override
    public void deleteShipObjectWorldClient() {
        final VsiClientShipWorld shipObjectWorldCopy = shipObjectWorld;
        if (shipObjectWorldCopy == null) {
            throw new IllegalStateException("shipObjectWorld was null when it should be not null?");
        }
        ShipFluidInteraction.clear(shipObjectWorldCopy);
        FloodedFluidClientCache.clear();
        FluidTopologyClientCache.clear();
        FluidOcclusionRenderer.clear();
        RetainedFluidRenderer.clear();
        ExteriorFluidFog.clear();
        shipObjectWorldCopy.destroyWorld();
        shipObjectWorld = null;
    }

    @Inject(
        method = "clearLevel",
        at = @At("TAIL")
    )
    private void postClearLevel(final CallbackInfo ci) {
        VsNetworkClient.detach();
        vs$clearShipWorld();
    }

    @Unique
    private void vs$clearShipWorld() {
        ClientShipMovement.INSTANCE.clear();
        ShipPieceRenderFrames.clear();
        FluidParcelRenderer.clear();
        ClientFluidTypes.clear();
        ShipDebugRenderer.clear();
        DistantShips.onDisconnect();
        if (shipObjectWorld != null) {
            deleteShipObjectWorldClient();
        } else {
            FloodedFluidClientCache.clear();
            FluidTopologyClientCache.clear();
            FluidOcclusionRenderer.clear();
            RetainedFluidRenderer.clear();
            ExteriorFluidFog.clear();
        }
    }
}
