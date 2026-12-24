package org.valkyrienskies.mod.common.render.batched;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.LongIterable;
import it.unimi.dsi.fastutil.longs.LongList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ChunkBufferBuilderPack;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;

public final class ShipSectionCompiler implements AutoCloseable {

    private static final Direction[] FACES = Direction.values();
    static final int LAYER_COUNT = ShipSectionMesh.CHUNK_LAYERS.length;

    static final class SectionUpload {
        int layerMask;
        final ByteBuffer[] layerBytes = new ByteBuffer[LAYER_COUNT];
        final QuadBucketer.Result[] layerMeta = new QuadBucketer.Result[LAYER_COUNT];
        ShipSectionMesh sortedMesh;
        TextureAtlasSprite[] animatedSprites;
        float minX, minY, minZ;
        float maxX, maxY, maxZ;

        SectionUpload() {
            for (int i = 0; i < LAYER_COUNT; i++) {
                layerMeta[i] = new QuadBucketer.Result();
            }
        }

        void reset() {
            layerMask = 0;
            Arrays.fill(layerBytes, null);
            sortedMesh = null;
            animatedSprites = null;
            minX = minY = minZ = Float.POSITIVE_INFINITY;
            maxX = maxY = maxZ = Float.NEGATIVE_INFINITY;
        }

        void expandBounds(final float bMinX, final float bMinY, final float bMinZ,
            final float bMaxX, final float bMaxY, final float bMaxZ) {
            if (bMinX < minX) minX = bMinX;
            if (bMinY < minY) minY = bMinY;
            if (bMinZ < minZ) minZ = bMinZ;
            if (bMaxX > maxX) maxX = bMaxX;
            if (bMaxY > maxY) maxY = bMaxY;
            if (bMaxZ > maxZ) maxZ = bMaxZ;
        }
    }

    private final ChunkBufferBuilderPack buffers = new ChunkBufferBuilderPack();
    private final RandomSource random = RandomSource.create();
    private final BlockPos.MutableBlockPos adjacent = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
    private final ShipShadeRemovingGetter shadeRemovingView = new ShipShadeRemovingGetter();
    private final OffsetVertexConsumer offsetConsumer = new OffsetVertexConsumer();
    private final PoseStack poseStack = new PoseStack();
    private final boolean[] startedMerged = new boolean[LAYER_COUNT];
    private final boolean[] startedSorted = new boolean[LAYER_COUNT];

    private final QuadBucketer[] bucketers = new QuadBucketer[LAYER_COUNT];
    private final SectionUpload uploadScratch = new SectionUpload();
    private final Set<TextureAtlasSprite> animatedScratch = new HashSet<>();

    /** Where the compiler reads the blocks of a section. Returns null for a missing section. */
    @FunctionalInterface
    interface SectionSource {
        LevelChunkSection get(long sectionPos);
    }

    void compileSectionsIntoMesh(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final ClientShip ship, final ShipBiomeTintCache biomeTints, final LongIterable sectionPositions,
        final ShipMesh mesh, final AnimatedSpriteIndex spriteIndex) {
        compileSectionsIntoMesh(level, dispatcher, shadeRemovingView.forShip(level, ship, biomeTints),
            biomeTints, secPos -> loadedSection(level, secPos), sectionPositions, mesh, spriteIndex);
    }

    void compileSectionsIntoMesh(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final BlockAndTintGetter renderView, final ShipBiomeTintCache biomeTints,
        final SectionSource source, final LongIterable sectionPositions, final ShipMesh mesh,
        final AnimatedSpriteIndex spriteIndex) {

        ModelBlockRenderer.enableCaching();
        try {
            final var it = sectionPositions.iterator();
            while (it.hasNext()) {
                final long secPos = it.nextLong();
                if (biomeTints != null) {
                    biomeTints.clearSection(secPos);
                }
                final LevelChunkSection section = source.get(secPos);
                compileAndUploadSection(level, dispatcher, renderView, section, secPos, mesh, spriteIndex);
            }
        } finally {
            ModelBlockRenderer.clearCache();
        }
    }

    int compileSectionsBudgeted(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final BlockAndTintGetter renderView, final SectionSource source,
        final LongList sectionPositions, final int startIndex, final ShipMesh mesh,
        final AnimatedSpriteIndex spriteIndex, final int maxSections, final long deadlineNanos,
        final boolean allowFirstOverBudget) {

        if (startIndex >= sectionPositions.size() || maxSections <= 0) {
            return 0;
        }
        int compiled = 0;
        ModelBlockRenderer.enableCaching();
        try {
            while (startIndex + compiled < sectionPositions.size() && compiled < maxSections) {
                if ((compiled > 0 || !allowFirstOverBudget) && System.nanoTime() >= deadlineNanos) {
                    break;
                }
                final long secPos = sectionPositions.getLong(startIndex + compiled);
                final LevelChunkSection section = source.get(secPos);
                compileAndUploadSection(level, dispatcher, renderView, section, secPos, mesh, spriteIndex);
                compiled++;
            }
        } finally {
            ModelBlockRenderer.clearCache();
        }
        return compiled;
    }

    private static LevelChunkSection loadedSection(final ClientLevel level, final long secPos) {
        final LevelChunk chunk = level.getChunk(SectionPos.x(secPos), SectionPos.z(secPos));
        final int sectionIndex = level.getSectionIndexFromSectionY(SectionPos.y(secPos));
        final LevelChunkSection[] allSections = chunk.getSections();
        if (sectionIndex < 0 || sectionIndex >= allSections.length) {
            return null;
        }
        return allSections[sectionIndex];
    }

    private boolean hasOnlyCulledFaces(final BlockRenderDispatcher dispatcher, final BlockAndTintGetter view,
        final BlockState state, final BlockPos pos) {
        if (state.getBlock().getClass() != Block.class || !state.isSolidRender(view, pos)) return false;
        final var model = dispatcher.getBlockModel(state);
        return model.getClass() == SimpleBakedModel.class && model.getQuads(state, null, random).isEmpty();
    }

    private boolean isInterior(final BlockAndTintGetter view, final LevelChunkSection section,
        final BlockState state, final int x, final int y, final int z) {
        for (final Direction face : FACES) {
            final int nx = x + face.getStepX();
            final int ny = y + face.getStepY();
            final int nz = z + face.getStepZ();
            final BlockState neighbor = ((nx | ny | nz) & ~15) == 0
                ? section.getBlockState(nx, ny, nz)
                : view.getBlockState(adjacent.setWithOffset(scratchPos, face));
            if (neighbor != state) return false;
        }
        return true;
    }

    private void compileAndUploadSection(final ClientLevel level, final BlockRenderDispatcher dispatcher,
        final BlockAndTintGetter renderView, final LevelChunkSection section, final long secPos,
        final ShipMesh mesh, final AnimatedSpriteIndex spriteIndex) {

        if (section == null || section.hasOnlyAir()) {
            mesh.removeSection(secPos);
            return;
        }

        final int sx = SectionPos.x(secPos);
        final int sy = SectionPos.y(secPos);
        final int sz = SectionPos.z(secPos);

        final int originX = sx << 4;
        final int originY = sy << 4;
        final int originZ = sz << 4;
        final int offX = originX - mesh.refX;
        final int offY = originY - mesh.refY;
        final int offZ = originZ - mesh.refZ;

        Arrays.fill(startedMerged, false);
        Arrays.fill(startedSorted, false);

        BlockState lastState = null;
        boolean cullInterior = false;
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    final BlockState state = section.getBlockState(lx, ly, lz);
                    final FluidState fluid = state.getFluidState();
                    final boolean hasFluid = !fluid.isEmpty();
                    final boolean hasModel = state.getRenderShape() == RenderShape.MODEL;
                    if (!hasFluid && !hasModel) {
                        continue;
                    }
                    scratchPos.set(originX + lx, originY + ly, originZ + lz);

                    if (hasFluid) {
                        final int fluidLayer = ShipSectionMesh.layerIndex(ItemBlockRenderTypes.getRenderLayer(fluid));
                        if (ShipSectionMesh.isSorted(fluidLayer)) {
                            dispatcher.renderLiquid(scratchPos, renderView, beginSorted(fluidLayer), state, fluid);
                        } else if (fluidLayer >= 0) {
                            final VertexConsumer consumer =
                                offsetConsumer.set(beginMerged(fluidLayer), offX, offY, offZ);
                            dispatcher.renderLiquid(scratchPos, renderView, consumer, state, fluid);
                        }
                    }

                    if (hasModel) {
                        if (state != lastState) {
                            lastState = state;
                            cullInterior = !hasFluid && hasOnlyCulledFaces(dispatcher, renderView, state, scratchPos);
                        }
                        if (cullInterior && isInterior(renderView, section, state, lx, ly, lz)) continue;
                        final Object modelData = BatchedModelRenderer.INSTANCE
                            .getModelData(renderView, level, scratchPos, state);
                        random.setSeed(state.getSeed(scratchPos));
                        for (final RenderType blockLayer : BatchedModelRenderer.INSTANCE
                            .getRenderTypes(dispatcher, state, random, modelData)) {
                            final int layerIndex = ShipSectionMesh.layerIndex(blockLayer);
                            if (layerIndex < 0) {
                                continue;
                            }
                            final BufferBuilder builder;
                            poseStack.pushPose();
                            if (ShipSectionMesh.isSorted(layerIndex)) {
                                builder = beginSorted(layerIndex);
                                poseStack.translate(lx, ly, lz);
                            } else {
                                builder = beginMerged(layerIndex);
                                poseStack.translate(offX + lx, offY + ly, offZ + lz);
                            }
                            BatchedModelRenderer.INSTANCE.renderModel(dispatcher, state, scratchPos,
                                renderView, poseStack, builder, true, random, modelData, blockLayer);
                            poseStack.popPose();
                        }
                    }
                }
            }
        }

        uploadScratch.reset();
        animatedScratch.clear();

        for (int i = 0; i < LAYER_COUNT; i++) {
            if (!startedMerged[i] && !startedSorted[i]) {
                continue;
            }
            final BufferBuilder.RenderedBuffer rendered =
                buffers.builder(ShipSectionMesh.CHUNK_LAYERS[i]).endOrDiscardIfEmpty();
            if (rendered == null) {
                continue;
            }
            if (startedSorted[i]) {
                try {
                    scanSortedBoundsAndSprites(rendered.vertexBuffer(), offX, offY, offZ,
                        spriteIndex, animatedScratch, uploadScratch);
                    final VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    vb.bind();
                    vb.upload(rendered);
                    VertexBuffer.unbind();
                    if (uploadScratch.sortedMesh == null) {
                        uploadScratch.sortedMesh = new ShipSectionMesh(originX, originY, originZ);
                    }
                    uploadScratch.sortedMesh.setBuffer(i, vb);
                    uploadScratch.layerMask |= 1 << i;
                } catch (final RuntimeException failure) {
                    if (uploadScratch.sortedMesh != null) {
                        uploadScratch.sortedMesh.close();
                        uploadScratch.sortedMesh = null;
                    }
                    throw failure;
                }
            } else {
                try {
                    final QuadBucketer bucketer = getBucketer(i);
                    final QuadBucketer.Result meta = uploadScratch.layerMeta[i];
                    bucketer.bucket(rendered.vertexBuffer(), spriteIndex, animatedScratch, meta);
                    if (meta.quadCount > 0 && meta.output != null) {
                        uploadScratch.layerBytes[i] = meta.output;
                        uploadScratch.layerMask |= 1 << i;
                        uploadScratch.expandBounds(meta.minX, meta.minY, meta.minZ,
                            meta.maxX, meta.maxY, meta.maxZ);
                    }
                } finally {
                    rendered.release();
                }
            }
        }

        if (!animatedScratch.isEmpty()) {
            uploadScratch.animatedSprites = animatedScratch.toArray(new TextureAtlasSprite[0]);
        }
        mesh.putSection(secPos, originX, originY, originZ, uploadScratch);
        uploadScratch.reset();
    }

    private QuadBucketer getBucketer(final int layerIndex) {
        QuadBucketer bucketer = bucketers[layerIndex];
        if (bucketer == null) {
            bucketer = new QuadBucketer();
            bucketers[layerIndex] = bucketer;
        }
        return bucketer;
    }

    private static void scanSortedBoundsAndSprites(final ByteBuffer vertexBuffer,
        final int offX, final int offY, final int offZ, final AnimatedSpriteIndex spriteIndex,
        final Set<TextureAtlasSprite> animatedOut, final SectionUpload upload) {
        final int totalBytes = vertexBuffer.remaining();
        final int vertexCount = totalBytes / QuadBucketer.VERTEX_BYTES;
        if (vertexCount <= 0) {
            return;
        }
        final long base = MemoryUtil.memAddress(vertexBuffer);
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int v = 0; v < vertexCount; v++) {
            final long addr = base + (long) v * QuadBucketer.VERTEX_BYTES;
            final float x = MemoryUtil.memGetFloat(addr) + offX;
            final float y = MemoryUtil.memGetFloat(addr + 4) + offY;
            final float z = MemoryUtil.memGetFloat(addr + 8) + offZ;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
            if (spriteIndex != null && (v & 3) == 0) {
                spriteIndex.collectIfAnimated(
                    MemoryUtil.memGetFloat(addr + 16), MemoryUtil.memGetFloat(addr + 20), animatedOut);
            }
        }
        upload.expandBounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private BufferBuilder beginMerged(final int layerIndex) {
        return begin(layerIndex, startedMerged);
    }

    private BufferBuilder beginSorted(final int layerIndex) {
        return begin(layerIndex, startedSorted);
    }

    /** The section's builder for a layer, begun on first use. */
    private BufferBuilder begin(final int layerIndex, final boolean[] started) {
        final BufferBuilder builder = buffers.builder(ShipSectionMesh.CHUNK_LAYERS[layerIndex]);
        if (!started[layerIndex]) {
            started[layerIndex] = true;
            if (LoadedMods.getIris()) {
                IrisCompat.beginWithoutExtending(builder, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            } else {
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            }
        }
        return builder;
    }

    @Override
    public void close() {
        for (int i = 0; i < bucketers.length; i++) {
            if (bucketers[i] != null) {
                bucketers[i].close();
                bucketers[i] = null;
            }
        }
    }
}
