package org.valkyrienskies.mod.mixinducks.client.render;

import it.unimi.dsi.fastutil.objects.ObjectList;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.LevelRenderer.RenderChunkInfo;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.util.datastructures.BlockPos2ByteOpenHashMap;

public interface LevelRendererVanillaDuck {

    void vs$addShipVisibleChunks(final Frustum frustum);

    VisibleChunkData vs$captureShipVisibleChunks();

    void vs$reloadShipVisibleChunks(VisibleChunkData data);

    public record VisibleChunkData(WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> shipRenderChunks, BlockPos2ByteOpenHashMap visibleShipChunks) {

    }
    @Nullable Object vs$worldGeometry(int x, int y, int z);

    default boolean vs$hasWorldGeometry(int x, int y, int z) {
        return vs$worldGeometry(x, y, z) != null;
    }

    boolean vs$isShipChunkVisible(int chunkX, int sectionY, int chunkZ);

    boolean vs$hasCompiledShipGeometry(ClientShip ship);

    boolean vs$hasDeferredVanillaShips();

    void vs$drawDeferredVanillaShipLayer(RenderType renderType, Matrix4f projectionMatrix);

    void vs$finishDeferredVanillaShips();

}
