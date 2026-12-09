import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.ticks.ProtoChunkTicks;

/**
 * A superflat world (bedrock, two dirt, grass, air above; the autotest worlds), lit by a real vanilla light
 * engine, standing in for the ClientLevel the light storages read from. The four methods collecting world
 * light calls are written the way Level and ClientChunkCache do them; everything else throws.
 */
public final class HarnessLevel extends HarnessLevelStubs implements LightChunkGetter {
    static final int MIN_Y = -64;
    static final int HEIGHT = 384;
    static final int SECTIONS = HEIGHT / 16;

    private final int radius;
    private final int size;
    private final ProtoChunk[] chunks;
    private final LevelLightEngine light;

    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    HarnessLevel(final int radiusChunks) {
        radius = radiusChunks;
        size = radius * 2 + 1;
        chunks = new ProtoChunk[size * size];
        final BiomeIds biomes = new BiomeIds();
        for (int cz = -radius; cz <= radius; cz++) {
            for (int cx = -radius; cx <= radius; cx++) {
                final LevelChunkSection[] sections = new LevelChunkSection[SECTIONS];
                for (int i = 0; i < SECTIONS; i++) {
                    sections[i] = new LevelChunkSection(
                        new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(),
                            PalettedContainer.Strategy.SECTION_STATES),
                        new PalettedContainer<>(biomes, biomes.only, PalettedContainer.Strategy.SECTION_BIOMES));
                }
                final LevelChunkSection bottom = sections[0];
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        bottom.setBlockState(x, 0, z, Blocks.BEDROCK.defaultBlockState(), false);
                        bottom.setBlockState(x, 1, z, Blocks.DIRT.defaultBlockState(), false);
                        bottom.setBlockState(x, 2, z, Blocks.DIRT.defaultBlockState(), false);
                        bottom.setBlockState(x, 3, z, Blocks.GRASS_BLOCK.defaultBlockState(), false);
                    }
                }
                final ChunkPos pos = new ChunkPos(cx, cz);
                final ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, sections,
                    new ProtoChunkTicks<>(), new ProtoChunkTicks<>(), this, null, null);
                chunk.initializeLightSources();
                chunks[index(cx, cz)] = chunk;
            }
        }
        // ThreadedLevelLightEngine's initializeLight + lightChunk, run inline.
        light = new LevelLightEngine(this, true, true);
        for (final ProtoChunk chunk : chunks) {
            final ChunkPos pos = chunk.getPos();
            final LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                if (!sections[i].hasOnlyAir()) {
                    light.updateSectionStatus(SectionPos.of(pos, chunk.getSectionYFromSectionIndex(i)), false);
                }
            }
            light.setLightEnabled(pos, true);
            light.retainData(pos, false);
        }
        for (final ProtoChunk chunk : chunks) {
            light.propagateLightSources(chunk.getPos());
        }
        while (light.hasLightWork()) {
            light.runLightUpdates();
        }
    }

    private int index(final int cx, final int cz) {
        return (cz + radius) * size + cx + radius;
    }

    /** ClientChunkCache.getChunk: the loaded chunk if this window holds it, else null (or a stand-in). */
    private ProtoChunk chunkOrNull(final int cx, final int cz) {
        if (cx < -radius || cx > radius || cz < -radius || cz > radius) return null;
        final ProtoChunk chunk = chunks[index(cx, cz)];
        final ChunkPos pos = chunk.getPos();
        return pos.x == cx && pos.z == cz ? chunk : null;
    }

    int radius() { return radius; }

    @Override public BlockState getBlockState(final BlockPos pos) {
        // Level.getBlockState: outside the build height is void air, else the chunk's state.
        if (isOutsideBuildHeight(pos)) return Blocks.VOID_AIR.defaultBlockState();
        final ProtoChunk chunk = chunkOrNull(pos.getX() >> 4, pos.getZ() >> 4);
        // An unloaded chunk reads as void air on the client (EmptyLevelChunk).
        return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    @Override public ChunkAccess getChunk(final int x, final int z, final ChunkStatus status, final boolean create) {
        final ProtoChunk chunk = chunkOrNull(x, z);
        if (chunk == null && create) throw new UnsupportedOperationException("harness has no empty chunk");
        return chunk;
    }

    @Override public LevelLightEngine getLightEngine() { return light; }
    @Override public int getMinBuildHeight() { return MIN_Y; }
    @Override public int getHeight() { return HEIGHT; }

    // LightChunkGetter
    @Override public LightChunk getChunkForLighting(final int x, final int z) { return chunkOrNull(x, z); }
    @Override public BlockGetter getLevel() { return this; }

    /** A one-entry biome id map: the sections need a biome container, nothing reads it. */
    private static final class BiomeIds implements IdMap<Holder<Biome>> {
        final Holder<Biome> only = Holder.direct(null);
        private final List<Holder<Biome>> all = ObjectArrayList.of(only);
        @Override public int getId(final Holder<Biome> value) { return value == only ? 0 : -1; }
        @Override public Holder<Biome> byId(final int id) { return id == 0 ? only : null; }
        @Override public int size() { return 1; }
        @Override public Iterator<Holder<Biome>> iterator() { return all.iterator(); }
    }
}
