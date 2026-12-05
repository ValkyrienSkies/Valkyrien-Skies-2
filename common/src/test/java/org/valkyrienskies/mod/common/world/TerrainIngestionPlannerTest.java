package org.valkyrienskies.mod.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        planner.addReady(ChunkPos.asLong(x, 0), x, false, 1);
    }

    @Test
    void partialSelectionMatchesNearestFirst() {
        planner.addPlayer(8, 8);
        final int[] xs = new Random(712).ints(200, 1, 10000).toArray();
        for (int x : xs) offer(x);
        IntStream.of(xs).sorted().limit(13).forEach(x -> assertEquals(x, planner.poll().payload()));
        assertEquals(xs.length - 13, planner.size());
    }

    @Test
    void overloadedCriticalLoadsStopAtFloorInHullDistanceOrder() {
        planner.addPlayer(8 * 16, 8);
        planner.addShip(0, 0, 32, 32, 100, 0, true);
        offer(8);
        offer(4);
        offer(1);
        long elapsed = 1;
        int loaded = 0;
        while (TerrainIngestionPlanner.hasBudget(loaded, 2, elapsed, 3)) {
            assertEquals(loaded == 0 ? 1 : 4, planner.poll().payload());
            loaded++;
            elapsed += 3;
        }
        assertEquals(2, loaded);
        assertEquals(8, planner.poll().payload());
        assertFalse(TerrainIngestionPlanner.hasBudget(2, 2, 0, 0));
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
        planner.addReady(ChunkPos.asLong(200, 0), 200, false, 8);
        offer(100);
        planner.addReady(ChunkPos.asLong(300, 0), 300, true, 8);
        offer(0);
        for (int expected : new int[] {200, 0, 300, 100}) assertEquals(expected, planner.poll().payload());
    }

    @Test
    void staticShipsOnlyAffectOrderingAndInvalidBoundsAreIgnored() {
        planner.addShip(0, 0, 16, 16, 50, 50, false);
        planner.addShip(Double.NaN, 0, 16, 16, 0, 0, true);
        offer(5);
        offer(0);
        assertFalse(planner.intersectsCritical(0, 0));
        assertEquals(0, planner.poll().payload());
        planner.addShip(0, 0, 16, 16, Double.NaN, Double.POSITIVE_INFINITY, true);
        assertTrue(planner.intersectsCritical(-1, 1));
        assertFalse(planner.intersectsCritical(-3, 0));
        planner.clear();
        assertEquals(0, planner.size());
        assertFalse(planner.intersectsCritical(0, 0));
        assertEquals(Double.POSITIVE_INFINITY, planner.focusDistanceSq(0, 0));
    }
}
