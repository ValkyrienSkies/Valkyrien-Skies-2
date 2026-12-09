package org.valkyrienskies.mod.client.render.portrait;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.TextureAtlas;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.joml.Matrix4f;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.mixin.accessors.client.render.LevelRendererAccessor;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.SodiumWorldRendererDuck;
import org.valkyrienskies.mod.mixinducks.client.render.IVSViewAreaMethods;

/**
 * Off-screen rendering of one ship into the framebuffer the caller has bound.
 *
 * <p>The geometry is the chunk renderer's own: each ship section's {@link ChunkRenderDispatcher.RenderChunk}
 * is drawn from the vertex buffers it has already built, translated to where that section sits. Nothing is
 * tessellated here and nothing reaches into the batched renderer, so a portrait works whichever world
 * backend is active.
 *
 * <p>Model-view and projection are borrowed for the call. The caller restores its own state afterwards.
 */
public final class ShipPortraitRenderer {
    private ShipPortraitRenderer() {
    }

    /**
     * Draws a ship as seen from a point in its own shipyard coordinates.
     *
     * <p>Under Sodium the ship's geometry is not in {@link ChunkRenderDispatcher.RenderChunk} buffers at
     * all — it is in Sodium's render regions — so that backend goes through
     * {@link org.valkyrienskies.mod.compat.sodium.SodiumCompat#renderShipPortrait} instead, which needs
     * the camera position to keep its world-position reconstruction exact.
     *
     * @param opaqueOnly skip the translucent layers
     * @param camX camera position in shipyard coordinates, used by the Sodium route
     * @param camY as above
     * @param camZ as above
     * @return whether anything was drawn
     */
    public static boolean render(final ClientLevel level, final ClientShip ship,
        final Matrix4f modelView, final Matrix4f projection,
        final double camX, final double camY, final double camZ, final boolean opaqueOnly) {
        RenderSystem.assertOnRenderThread();
        if (level == null || ship == null) {
            return false;
        }
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
            return renderSodium(ship, modelView, projection, camX, camY, camZ);
        }
        final AABBic bounds = ship.getShipAABB();
        if (bounds == null) {
            return false;
        }
        final IVSViewAreaMethods viewArea = viewArea();
        if (viewArea == null) {
            return false;
        }

        // A portrait has no distance to fade over, and inheriting the world's fog would lay the sky's
        // colour over a ship being drawn a few inches from a virtual camera.
        final float fogStart = RenderSystem.getShaderFogStart();
        final float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);

        final List<RenderType> layers = RenderType.chunkBufferLayers();
        final Matrix4f matrix = new Matrix4f();
        final boolean[] drew = {false};
        try {
            ship.getActiveChunksSet().forEach((cx, cz) -> {
                if (level.getChunk(cx, cz, ChunkStatus.FULL, false) == null) return;
                for (int sy = Math.max(level.getMinSection(), bounds.minY() >> 4);
                    sy <= Math.min(level.getMaxSection() - 1, (bounds.maxY() - 1) >> 4); sy++) {
                    final ChunkRenderDispatcher.RenderChunk chunk = viewArea.vs$getShipRenderChunk(cx, sy, cz);
                    if (chunk == null) return;
                    final BlockPos origin = chunk.getOrigin();
                    matrix.set(modelView).translate(origin.getX(), origin.getY(), origin.getZ());
                    for (int i = 0; i < layers.size(); i++) {
                        final RenderType layer = layers.get(i);
                        if (opaqueOnly && layer == RenderType.translucent()) continue;
                        final VertexBuffer buffer = chunk.getBuffer(layer);
                        if (buffer == null) continue;
                        layer.setupRenderState();
                        RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
                        buffer.drawWithShader(matrix, projection,
                            GameRenderer.getPositionColorTexLightmapShader());
                        VertexBuffer.unbind();
                        layer.clearRenderState();
                        drew[0] = true;
                    }
                }
            });
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
        }
        return drew[0];
    }

    /** The level's view area, which owns the ship render chunks. Null when it is not the vanilla one. */
    private static IVSViewAreaMethods viewArea() {
        final var levelRenderer = Minecraft.getInstance().levelRenderer;
        if (levelRenderer == null) return null;
        final Object area = ((LevelRendererAccessor) levelRenderer).getViewArea();
        return area instanceof IVSViewAreaMethods methods ? methods : null;
    }

    /**
     * The Sodium backend: the ship's geometry is in Sodium's render regions, not in RenderChunk
     * buffers, so the ship pass draws it with the ship transform bypassed.
     */
    private static boolean renderSodium(final ClientShip ship, final Matrix4f modelView,
        final Matrix4f projection, final double camX, final double camY, final double camZ) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (!(renderer instanceof SodiumWorldRendererDuck duck)) {
            return false;
        }
        final RenderSectionManager manager = duck.vs$getRenderSectionManager();
        if (manager == null) {
            return false;
        }
        final float fogStart = RenderSystem.getShaderFogStart();
        final float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(Float.MAX_VALUE);
        RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
        try {
            return SodiumCompat.renderShipPortrait(manager,
                new ChunkRenderMatrices(projection, modelView), camX, camY, camZ, ship);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
        }
    }
}