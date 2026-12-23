package org.valkyrienskies.mod.client.render.portrait;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Matrix3f;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixinducks.client.render.LevelRendererVanillaDuck;

/**
 * Off-screen rendering of one ship, from the geometry the world backend has already built.
 *
 * <p>A portrait camera sits in the ship's shipyard coordinates. Rather than teach the ship pass a second
 * coordinate system, the camera is moved into the world: placed where the ship's transform puts that
 * shipyard point, with the ship's rotation and scale taken back out of the view. The world's own ship
 * pass then draws the ship through its usual transform, and the two cancel — the caller sees the ship
 * exactly as from the shipyard camera, while every world-space lookup the ship shader makes (block and
 * sky light, the light flood, ship shadows, biome tint, ship-to-ship AO) lands where the ship actually
 * is. A portrait is therefore lit the way the ship looks in the world, not the way the empty shipyard
 * would light it.
 *
 * <p>Two things differ from the world pass: the ship is drawn whole, not culled against the world
 * camera's frustum, and its section list is built for the call rather than taken from the frame.
 */
public final class ShipPortraitRenderer {
    private static final Logger LOGGER = LoggerFactory.getLogger("VS2-portrait");

    private static DynamicTexture whiteLightmap;
    private static MultiBufferSource.BufferSource blockEntityBuffers;

    private ShipPortraitRenderer() {
    }

    public static boolean render(final ClientLevel level, final ClientShip ship,
        final Matrix4f modelView, final Matrix4f projection,
        final double cameraX, final double cameraY, final double cameraZ,
        final boolean opaqueOnly, final boolean fullBright, final boolean renderBlockEntities) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(modelView, "modelView");
        Objects.requireNonNull(projection, "projection");

        // Shader packs: the ship is drawn with VS's own ship program rather than the pack's, since a pack's
        // terrain program writes its G-buffers and not the caller's framebuffer (see the Sodium begin()
        // redirect). A portrait under a pack is therefore lit and shaded the way VS lights ships without one.

        // The shipyard camera, moved into the world: see the class comment.
        final Matrix4dc shipToWorld = ship.getRenderTransform().getShipToWorld();
        final Vector3d worldCamera = shipToWorld.transformPosition(new Vector3d(cameraX, cameraY, cameraZ));
        final Matrix4d worldToShipLinear = new Matrix4d(shipToWorld).setTranslation(0.0, 0.0, 0.0).invert();
        final Matrix4f worldModelView = new Matrix4f(new Matrix4d(modelView).mul(worldToShipLinear));

        final int lightmap = fullBright ? whiteLightmap() : -1;

        // A portrait has no distance to fade over. Left at the world's values, the fog would lay the sky's
        // colour over a ship drawn from a camera the world's fog knows nothing about.
        final float fogStart = RenderSystem.getShaderFogStart();
        final float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        boolean drew;
        try {
            drew = renderGeometry(ship, worldModelView, projection, worldCamera, opaqueOnly, lightmap);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
        }
        if (renderBlockEntities) {
            final boolean[] drewBlockEntities = {false};
            final Runnable draw = () -> drewBlockEntities[0] =
                renderBlockEntities(level, ship, modelView, projection, cameraX, cameraY, cameraZ, fullBright);
            // While a pack renders the world, Iris swaps RenderType shaders for G-buffer programs; keep the
            // block entities on vanilla ones so they land in the caller's framebuffer.
            if (LoadedMods.getIris() && IrisCompat.isIrisShaderActive()) {
                IrisCompat.withVanillaRenderTypeShaders(draw);
            } else {
                draw.run();
            }
            drew |= drewBlockEntities[0];
        }
        return drew;
    }

    /** Portraits keep no geometry of their own; see {@link org.valkyrienskies.mod.api.render.ShipPortraits#forget}. */
    public static void forget(final long shipId) {
    }

    private static boolean renderGeometry(final ClientShip ship, final Matrix4f worldModelView,
        final Matrix4f projection, final Vector3d camera, final boolean opaqueOnly, final int lightmap) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
            // A direct static call per branch, as in SodiumDispatch, so only the installed generation's
            // compat class is ever loaded.
            return switch (ValkyrienCommonMixinConfigPlugin.getSodiumGeneration()) {
                case LEGACY -> org.valkyrienskies.mod.compat.sodium.SodiumCompat.renderShipPortrait(ship,
                    projection, worldModelView, camera.x, camera.y, camera.z, opaqueOnly, lightmap);
                case MODERN -> org.valkyrienskies.mod.compat.sodium09.SodiumCompat.renderShipPortrait(ship,
                    projection, worldModelView, camera.x, camera.y, camera.z, opaqueOnly, lightmap);
                // getVSRenderer() says SODIUM only when one of the two is present, so this is a broken
                // invariant, not a configuration to tolerate.
                case NONE -> throw new IllegalStateException("VS renderer is SODIUM but no Sodium generation is loaded");
            };
        }
        final LevelRenderer levelRenderer = Minecraft.getInstance().levelRenderer;
        return ((LevelRendererVanillaDuck) levelRenderer).vs$renderShipPortrait(ship, worldModelView, projection,
            camera.x, camera.y, camera.z, opaqueOnly, lightmap);
    }

    /**
     * Block entities, drawn straight from shipyard coordinates: their renderers take a pose and a packed
     * light, so they need no world camera. Each renderer is called directly rather than through the
     * dispatcher, whose distance check measures from the world camera and would cull every one of them.
     */
    private static boolean renderBlockEntities(final ClientLevel level, final ClientShip ship,
        final Matrix4f modelView, final Matrix4f projection,
        final double cameraX, final double cameraY, final double cameraZ, final boolean fullBright) {
        final List<BlockEntity> blockEntities = new ArrayList<>();
        ship.getActiveChunksSet().forEach((chunkX, chunkZ) -> {
            final LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, false);
            if (chunk != null) blockEntities.addAll(chunk.getBlockEntities().values());
        });
        if (blockEntities.isEmpty()) return false;

        final Minecraft minecraft = Minecraft.getInstance();
        final BlockEntityRenderDispatcher dispatcher = minecraft.getBlockEntityRenderDispatcher();
        // Our own buffers: the shared ones may hold the world's unflushed entity geometry mid-frame, and
        // flushing them here would draw it with the portrait's matrices.
        if (blockEntityBuffers == null) blockEntityBuffers = MultiBufferSource.immediate(new BufferBuilder(256));
        final float partialTick = minecraft.getFrameTime();

        final PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(modelView);
        poseStack.last().normal().set(new Matrix3f(modelView).invert().transpose());

        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
        final PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        modelViewStack.setIdentity();
        RenderSystem.applyModelViewMatrix();
        boolean drew = false;
        try {
            for (final BlockEntity blockEntity : blockEntities) {
                final BlockEntityRenderer<BlockEntity> renderer = dispatcher.getRenderer(blockEntity);
                if (renderer == null) continue;
                final BlockPos pos = blockEntity.getBlockPos();
                poseStack.pushPose();
                poseStack.translate(pos.getX() - cameraX, pos.getY() - cameraY, pos.getZ() - cameraZ);
                final int light = fullBright ? LightTexture.FULL_BRIGHT : LevelRenderer.getLightColor(level, pos);
                renderer.render(blockEntity, partialTick, poseStack, blockEntityBuffers, light, OverlayTexture.NO_OVERLAY);
                poseStack.popPose();
                drew = true;
            }
            blockEntityBuffers.endBatch();
        } finally {
            modelViewStack.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
        }
        return drew;
    }

    /**
     * A lightmap that is white at every coordinate. Both backends read the lightmap from shader texture
     * slot 2, so swapping this in after the pass has set up makes every light coordinate the ship shader
     * computes sample as full brightness, while ambient occlusion and directional shade still apply.
     */
    private static int whiteLightmap() {
        if (whiteLightmap == null) {
            final DynamicTexture texture = new DynamicTexture(16, 16, false);
            final NativeImage pixels = Objects.requireNonNull(texture.getPixels());
            pixels.fillRect(0, 0, 16, 16, 0xFFFFFFFF);
            texture.upload();
            whiteLightmap = texture;
        }
        return whiteLightmap.getId();
    }
}
