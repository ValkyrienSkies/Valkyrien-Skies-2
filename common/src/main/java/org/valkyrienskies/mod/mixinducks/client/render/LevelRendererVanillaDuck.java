package org.valkyrienskies.mod.mixinducks.client.render;

import it.unimi.dsi.fastutil.objects.ObjectList;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.LevelRenderer.RenderChunkInfo;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.util.datastructures.BlockPos2ByteOpenHashMap;

public interface LevelRendererVanillaDuck {

    void vs$addShipVisibleChunks(final Frustum frustum);

    VisibleChunkData vs$captureShipVisibleChunks();

    void vs$reloadShipVisibleChunks(VisibleChunkData data);

    public record VisibleChunkData(WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> shipRenderChunks, BlockPos2ByteOpenHashMap visibleShipChunks) {

    }
    boolean vs$hasWorldGeometry(int x, int y, int z);

    boolean vs$isShipChunkVisible(int chunkX, int sectionY, int chunkZ);

    boolean vs$hasCompiledShipGeometry(ClientShip ship);

    boolean vs$hasDeferredVanillaShips();

    void vs$drawDeferredVanillaShipLayer(RenderType renderType, Matrix4f projectionMatrix);

    void vs$finishDeferredVanillaShips();

    /**
     * Draws one ship, whole and unculled, through the ship layer pass, from a camera given in world
     * coordinates. Used by ship portraits.
     *
     * @param lightmapOverride a texture to use as the lightmap in place of the world's, or -1
     * @return whether any layer had geometry to draw
     */
    boolean vs$renderShipPortrait(ClientShip ship, Matrix4f modelView, Matrix4f projection,
        double camX, double camY, double camZ, boolean opaqueOnly, int lightmapOverride);

}
