package org.valkyrienskies.mod.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.mod.common.BlockStateInfo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.assembly.ShipAssembler;
import org.valkyrienskies.mod.common.schematic.VdexWrapper;
import org.valkyrienskies.mod.util.ShipAwareDismount;

final class ShipChecks {
    private record Deck(ServerLevel level, ServerShip ship, BlockPos origin, BlockPos local) {
        void delete() {
            ShipAssembler.INSTANCE.deleteShip(level, ship, true, false);
        }
    }

    private static Deck assemble(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlock(origin.west(), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(origin, Blocks.GOLD_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(origin.east(), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        final ServerShip ship = ShipAssembler.assembleToShip(level, Set.of(origin.west(), origin, origin.east()), 1.0);
        ship.setStatic(true);
        final Vector3d center = ship.getWorldToShip().transformPosition(
            new Vector3d(origin.getX() + 0.5, origin.getY() + 0.5, origin.getZ() + 0.5));
        return new Deck(level, ship, origin, BlockPos.containing(center.x, center.y, center.z));
    }

    static void assemblyPreservesBlocks(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        try {
            for (int x = -1; x <= 1; x++) {
                helper.assertTrue(deck.level.getBlockState(deck.origin.offset(x, 0, 0)).isAir(), "Source block remained");
                final Block expected = x == 0 ? Blocks.GOLD_BLOCK : Blocks.IRON_BLOCK;
                helper.assertTrue(deck.level.getBlockState(deck.local.offset(x, 0, 0)).is(expected), "Ship block changed");
            }
        } finally {
            deck.delete();
        }
        helper.succeed();
    }

    static void removingReweightedBlockPreservesMass(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        helper.runAfterDelay(12, () -> {
            try {
                final var world = VSGameUtilsKt.getShipObjectWorld(deck.level);
                final var ship = world.getLoadedShips().getById(deck.ship.getId());
                helper.assertTrue(ship != null, "Ship was not loaded before reweighting");
                final BlockPos pos = deck.local.east();
                final var info = BlockStateInfo.INSTANCE.get(deck.level.getBlockState(pos));
                final double remaining = ship.getInertiaData().getMass() - info.getFirst();
                final double adjusted = info.getFirst() * 0.1;
                world.onSetBlock(pos.getX(), pos.getY(), pos.getZ(), VSGameUtilsKt.getDimensionId(deck.level),
                    info.getSecond(), info.getSecond(), info.getFirst(), adjusted);
                helper.assertTrue(Math.abs(ship.getInertiaData().getMass() - remaining - adjusted) < 1e-6,
                    "Reweighting did not update the ship mass");
                helper.assertTrue(deck.level.removeBlock(pos, false), "Reweighted block was not removed");
                helper.assertTrue(Math.abs(ship.getInertiaData().getMass() - remaining) < 1e-6,
                    "Removing a reweighted block changed the mass of its neighbours");
            } finally {
                deck.delete();
            }
            helper.succeed();
        });
    }

    static void dismountReturnsToWorld(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        try {
            final Vec3 target = Vec3.atBottomCenterOf(deck.origin.above());
            final Vec3 result = ShipAwareDismount.tryShipyardSpots(deck.level, helper.makeMockPlayer(), deck.ship,
                List.of(target.add(0, 3, 0), target.add(0, 0.1, 0)), 0);
            helper.assertTrue(result != null && result.distanceToSqr(target) < 1.0E-6, "Expected a world-space deck position");
        } finally {
            deck.delete();
        }
        helper.succeed();
    }

    static void poisAreVisibleFromLandAndShip(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        final BlockPos ship = deck.local.above();
        final BlockPos land = deck.origin.above().south(2);
        for (final BlockPos marker : List.of(ship, land, land.above(4))) {
            deck.level.setBlock(marker, Blocks.LODESTONE.defaultBlockState(), Block.UPDATE_ALL);
        }
        helper.runAfterDelay(5, () -> {
            try {
                final PoiManager manager = deck.level.getPoiManager();
                for (final BlockPos seed : List.of(land, ship)) {
                    final List<BlockPos> square = manager.getInSquare(type -> type.is(PoiTypes.LODESTONE), seed, 3,
                        PoiManager.Occupancy.ANY).map(PoiRecord::getPos).toList();
                    final List<BlockPos> nearby = manager.getInRange(type -> type.is(PoiTypes.LODESTONE), seed, 3,
                        PoiManager.Occupancy.ANY).map(PoiRecord::getPos).toList();
                    helper.assertTrue(square.size() == 3 && square.containsAll(List.of(ship, land, land.above(4))),
                        "Wrong square search from " + seed + " " + square);
                    helper.assertTrue(nearby.size() == 2 && nearby.containsAll(List.of(ship, land)),
                        "Wrong radius search from " + seed + " " + nearby);
                    final BlockPos other = seed.equals(ship) ? land : ship;
                    helper.assertTrue(manager.getCountInRange(type -> type.is(PoiTypes.LODESTONE), seed, 3,
                        PoiManager.Occupancy.ANY) == 2, "Wrong count from " + seed);
                    helper.assertTrue(manager.findClosest(type -> type.is(PoiTypes.LODESTONE), other::equals, seed,
                        3, PoiManager.Occupancy.ANY).filter(other::equals).isPresent(), "No match across spaces");
                    helper.assertTrue(manager.getRandom(type -> type.is(PoiTypes.LODESTONE), other::equals,
                        PoiManager.Occupancy.ANY, seed, 3, deck.level.getRandom()).filter(other::equals).isPresent(),
                        "Random search did not honor the predicate");
                }
                final BlockPos above = deck.origin.above();
                helper.assertTrue(manager.findClosest(type -> type.is(PoiTypes.LODESTONE), above, 3,
                    PoiManager.Occupancy.ANY).filter(ship::equals).isPresent(), "Nearest lodestone is on the ship");
                helper.assertTrue(manager.findClosestWithType(type -> type.is(PoiTypes.LODESTONE), above, 3,
                    PoiManager.Occupancy.ANY).filter(pair -> pair.getSecond().equals(ship)).isPresent(),
                    "Typed search chose the wrong lodestone");
                final List<BlockPos> sorted = manager.findAllClosestFirstWithType(type -> type.is(PoiTypes.LODESTONE),
                    pos -> true, above, 3, PoiManager.Occupancy.ANY).map(pair -> pair.getSecond()).toList();
                helper.assertTrue(sorted.equals(List.of(ship, land)), "Wrong distance order " + sorted);
            } finally {
                deck.delete();
            }
            helper.succeed();
        });
    }

    static void vdexSavesShipBlocks(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        helper.runAfterDelay(5, () -> {
            final VdexWrapper wrapper = VdexWrapper.INSTANCE;
            final String name = "gametest-" + UUID.randomUUID();
            try {
                try {
                    wrapper.saveShip(deck.level, deck.ship, name, "GameTest", "");
                    final var saved = wrapper.loadShipRaw(deck.level, name);
                    final var ships = saved.getMetadata().getShips();
                    helper.assertTrue(ships.size() == 1, "Expected one ship");
                    helper.assertTrue(saved.getMetadata().getShipIdToIndex().getOrDefault(deck.ship.getId(), -1) == 0,
                        "Expected the main ship at index zero");
                    final var pivot = ships.get(0).getTemplatePivot();
                    final BlockPos min = deck.local.west();
                    final Vector3d expected = new Vector3d(deck.ship.getTransform().getPositionInModel())
                        .sub(min.getX(), min.getY(), min.getZ());
                    helper.assertTrue(pivot != null && expected.distance(pivot) < 1e-6, "Lost the template pivot");
                    final var tag = saved.getNbtData().get(ships.get(0).getNbtFile());
                    helper.assertTrue(tag != null && tag.getList("blocks", Tag.TAG_COMPOUND).size() == 3,
                        "Expected three blocks in the VDex structure");
                } finally {
                    Files.deleteIfExists(wrapper.getSchematicDirectory(deck.level.getServer()).resolve(name + ".vdex"));
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                deck.delete();
            }
            helper.succeed();
        });
    }

    static void removingBridgeSeparatesShip(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        helper.runAfterDelay(12, () -> {
            final List<ServerShip> pieces = new ArrayList<>();
            try {
                final var loaded = VSGameUtilsKt.getShipObjectWorld(deck.level).getLoadedShips().getById(deck.ship.getId());
                helper.assertTrue(loaded != null, "Ship was not loaded before splitting");
                loaded.getActiveChunksSet().forEach((x, z) -> deck.level.getChunk(x, z));
                helper.assertTrue(deck.level.removeBlock(deck.local, false), "Bridge was not removed");
                ValkyrienSkiesMod.getSplitHandler().split(deck.level, deck.ship.getId(), pieces::add);
                helper.assertTrue(pieces.size() == 1, "Expected one detached piece");
                final boolean west = deck.level.getBlockState(deck.local.west()).is(Blocks.IRON_BLOCK);
                final boolean east = deck.level.getBlockState(deck.local.east()).is(Blocks.IRON_BLOCK);
                helper.assertTrue(west != east, "Expected one block on the original ship");
                final BlockPos other = west ? deck.origin.east() : deck.origin.west();
                final Vector3d point = pieces.get(0).getWorldToShip().transformPosition(
                    new Vector3d(other.getX() + 0.5, other.getY() + 0.5, other.getZ() + 0.5));
                helper.assertTrue(deck.level.getBlockState(BlockPos.containing(point.x, point.y, point.z)).is(Blocks.IRON_BLOCK),
                    "Missing block on the detached piece");
            } finally {
                pieces.forEach(ship -> ShipAssembler.INSTANCE.deleteShip(deck.level, ship, true, false));
                deck.delete();
            }
            helper.succeed();
        });
    }

    static void pathTargetsTopOfDeck(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        helper.runAfterDelay(12, () -> {
            try {
                final Pig pig = new Pig(EntityType.PIG, deck.level);
                pig.moveTo(Vec3.atBottomCenterOf(deck.origin.west().above()));
                pig.setOnGround(true);
                final var path = pig.getNavigation().createPath(deck.origin.east(), 0);
                helper.assertTrue(path != null && path.canReach(), "No path across deck");
                helper.assertTrue(path.getTarget().equals(deck.origin.east().above()), "Path targets the hull");
            } finally {
                deck.delete();
            }
            helper.succeed();
        });
    }

    static void terrainMatchesBlockStates(final GameTestHelper helper) {
        final var biomeRegistry = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        final var biomes = new LevelChunkSection(biomeRegistry).getBiomes();
        final var core = ValkyrienSkiesMod.getVsCore();
        final var pos = new Vector3i(-18, -2, 45);
        final var cache = BlockStateInfo.INSTANCE.getCache();
        for (final int size : new int[]{1, 2, 4, 17, 256, 320}) {
            final var first = size == 2 ? Blocks.STONE.defaultBlockState() : Block.stateById(0);
            final var states = new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, first,
                PalettedContainer.Strategy.SECTION_STATES);
            final var expected = core.newDenseTerrainUpdateBuilder(pos.x, pos.y, pos.z);
            for (int i = 0; i < 4096; i++) {
                final int x = i & 15;
                final int y = i >> 8;
                final int z = (i >> 4) & 15;
                final var state = size == 2
                    ? ((i & 1) == 0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState()
                    : Block.stateById(i * 37 % size);
                states.getAndSet(x, y, z, state);
                final var info = cache.get(state);
                expected.addBlock(x, y, z, info == null ? core.getBlockTypes().getAir() : info.getSecond());
            }
            final var section = new LevelChunkSection(states, biomes);
            helper.assertTrue(expected.build().equals(VSGameUtilsKt.toDenseVoxelUpdate(section, pos)),
                "Terrain differs from block states for palette size " + size);
        }
        helper.succeed();
    }

    static void deletingShipClearsBlocks(final GameTestHelper helper) {
        final Deck deck = assemble(helper);
        helper.runAfterDelay(5, () -> {
            deck.delete();
            helper.runAfterDelay(2, () -> {
                final var world = VSGameUtilsKt.getShipObjectWorld(deck.level);
                helper.assertTrue(world.getAllShips().getById(deck.ship.getId()) == null, "Deleted ship still exists");
                helper.assertTrue(deck.level.getBlockState(deck.local).isAir(), "Deleted ship left blocks behind");
                helper.succeed();
            });
        });
    }
}
