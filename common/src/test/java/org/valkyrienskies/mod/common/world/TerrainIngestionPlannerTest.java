package org.valkyrienskies.mod.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import net.minecraft.world.level.ChunkPos;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;

class TerrainIngestionPlannerTest {
    private final TerrainIngestionPlanner<Integer> planner = new TerrainIngestionPlanner<>();

    private void offer(final int x) {
        planner.addReady(ChunkPos.asLong(x, 0), x, false, false);
    }

    @Test
    void partialSelectionMatchesNearestFirst() {
        planner.addPlayer(8, 8);
        final int[] xs = new Random(712).ints(200, 1, 10000).toArray();
        for (int x : xs) offer(x);
        IntStream.of(xs).sorted().limit(13).forEach(x -> assertEquals(x, planner.next(0, 0, 1, 0, 5).payload()));
        assertEquals(xs.length - 13, planner.size());
    }

    @Test
    void criticalDeadlineIsSeparateAndOrdinaryFloorSurvives() {
        planner.addPlayer(8 * 16, 8);
        planner.addShip(0, 0, 32, 32, 100, 0, true);
        offer(8);
        offer(4);
        offer(1);
        offer(100);
        offer(200);
        offer(300);
        assertEquals(1, planner.next(0, 0, 2, 1, 3).payload());
        assertEquals(4, planner.next(1, 0, 2, 5, 3).payload());
        assertEquals(100, planner.next(2, 0, 2, 6, 3).payload());
        assertEquals(200, planner.next(3, 1, 2, 7, 3).payload());
        assertNull(planner.next(4, 2, 2, 8, 3));
        assertNull(planner.next(4096, 0, 4096, 0, 3));
    }

    @Test
    void spatialDiscoveryFindsCriticalTailAndDeduplicatesOverlaps() {
        final LongLinkedOpenHashSet backlog = new LongLinkedOpenHashSet();
        for (int i = 100; i < 10100; i++) backlog.add(ChunkPos.asLong(i, 0));
        final long target = ChunkPos.asLong(5, 0);
        backlog.add(target);
        planner.addShip(0, 0, 32, 32, 96, 0, true);
        planner.addShip(64, 0, 80, 16, 0, 0, true);
        planner.plan(backlog, pos -> true, ChunkPos::getX, pos -> false, 1, 1, 4, () -> 2);
        assertEquals(target, planner.next(0, 0, 1, 2, 4).position());
        assertEquals(1, planner.size());
    }

    @Test
    void unreadyColumnRetriesWithoutAnotherEvent() {
        final LongLinkedOpenHashSet backlog = new LongLinkedOpenHashSet(new long[] {1, 2});
        planner.plan(backlog, pos -> true, pos -> pos == 1 ? null : 2, pos -> false, 1, 1, 0, () -> 1);
        assertEquals(2, planner.next(0, 0, 1, 1, 0).position());
        backlog.remove(2L);
        planner.clear();
        assertTrue(backlog.contains(1L));
        planner.plan(backlog, pos -> true, pos -> 1, pos -> false, 2, 1, 0, () -> 1);
        assertEquals(1, planner.next(0, 0, 1, 1, 0).position());
    }

    @Test
    void splitPiecesUseTheirOwnBoundsAndMotion() {
        final Matrix4d identity = new Matrix4d();
        final Vector3d velocity = new Vector3d(96, 0, 0);
        planner.addPiece(new ShipPhysicalPiece(1, "dim", new AABBd(0, 0, 0, 16, 16, 16), identity, List.of()),
            identity, velocity, true);
        planner.addPiece(new ShipPhysicalPiece(1, "dim", new AABBd(512, 0, 0, 528, 16, 16),
            new Matrix4d().translation(512, 0, 0).rotateY(Math.PI), List.of()), identity, velocity, true);
        assertTrue(planner.intersectsCritical(6, 0));
        assertTrue(planner.intersectsCritical(27, 0));
        assertFalse(planner.intersectsCritical(38, 0));
        assertFalse(planner.intersectsCritical(16, 0));
    }

    @Test
    void oldestReservationSurvivesCriticalAndShipyardArrivals() {
        planner.addShip(0, 0, 16, 16, 0, 0, true);
        planner.addReady(ChunkPos.asLong(200, 0), 200, false, true);
        offer(100);
        planner.addReady(ChunkPos.asLong(300, 0), 300, true, false);
        offer(0);
        for (int expected : new int[] {200, 0, 300, 100}) assertEquals(expected, planner.next(0, 0, 1, 0, 5).payload());
    }

    @Test
    void staticShipsOnlyAffectOrderingAndInvalidBoundsAreIgnored() {
        planner.addShip(0, 0, 16, 16, 50, 50, false);
        planner.addShip(Double.NaN, 0, 16, 16, 0, 0, true);
        offer(5);
        offer(0);
        assertFalse(planner.intersectsCritical(0, 0));
        assertEquals(0, planner.next(0, 0, 1, 0, 5).payload());
        planner.addShip(0, 0, 16, 16, Double.NaN, Double.POSITIVE_INFINITY, true);
        assertTrue(planner.intersectsCritical(-1, 1));
        assertFalse(planner.intersectsCritical(-3, 0));
        planner.clear();
        assertEquals(0, planner.size());
        assertFalse(planner.intersectsCritical(0, 0));
        assertEquals(Double.POSITIVE_INFINITY, planner.focusDistanceSq(0, 0));
    }
}
