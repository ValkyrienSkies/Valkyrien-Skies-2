package org.valkyrienskies.mod.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class TerrainIngestionPlannerTest {
    private static List<Long> order(final TerrainIngestionPlanner<String> planner) {
        final List<Long> positions = new ArrayList<>();
        for (int i = 0; i < planner.size(); i++) positions.add(planner.position(i));
        return positions;
    }

    @Test
    void columnsAreOrderedNearestFirst() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addPlayer(8, 8);
        planner.addReady(ChunkPos.asLong(10, 0), "far", false);
        planner.addReady(ChunkPos.asLong(1, 0), "near", false);
        planner.addReady(ChunkPos.asLong(0, 0), "here", false);
        planner.addReady(ChunkPos.asLong(-4, 0), "mid", false);
        planner.plan();
        assertEquals(List.of(ChunkPos.asLong(0, 0), ChunkPos.asLong(1, 0), ChunkPos.asLong(-4, 0),
            ChunkPos.asLong(10, 0)), order(planner));
        assertEquals("here", planner.payload(0));
        assertEquals("far", planner.payload(3));
        assertFalse(planner.isCritical(0));
    }

    @Test
    void dynamicShipLookaheadColumnsAreCriticalAndFirst() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addPlayer(-1000, -1000);
        planner.addShip(0, 0, 32, 32, 100, 0, true);
        planner.addReady(ChunkPos.asLong(-62, -62), "player", false);
        planner.addReady(ChunkPos.asLong(8, 0), "ahead", false);
        planner.addReady(ChunkPos.asLong(10, 0), "past lookahead", false);
        planner.addReady(ChunkPos.asLong(-2, 0), "behind", false);
        planner.addReady(ChunkPos.asLong(1, 1), "under", false);
        planner.plan();

        assertTrue(planner.isCritical(0));
        assertTrue(planner.isCritical(1));
        assertFalse(planner.isCritical(2));
        assertTrue(List.of("ahead", "under").contains(planner.payload(0)));
        assertTrue(List.of("ahead", "under").contains(planner.payload(1)));
        assertEquals("player", planner.payload(2));
    }

    @Test
    void marginReachesNeighbouringColumns() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addShip(0, 0, 16, 16, 0, 0, true);
        assertTrue(planner.intersectsCritical(-1, 0));
        assertTrue(planner.intersectsCritical(1, 1));
        assertFalse(planner.intersectsCritical(-3, 0));
        assertFalse(planner.intersectsCritical(0, 3));
    }

    @Test
    void staticShipsOnlyAffectOrdering() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addShip(0, 0, 16, 16, 50, 50, false);
        planner.addReady(ChunkPos.asLong(5, 5), "far", false);
        planner.addReady(ChunkPos.asLong(0, 0), "under", false);
        planner.plan();
        assertFalse(planner.isCritical(0));
        assertEquals("under", planner.payload(0));
    }

    @Test
    void shipyardColumnsPrecedeBudgetedWorldColumns() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addShip(0, 0, 16, 16, 0, 0, true);
        planner.addReady(ChunkPos.asLong(3, 0), "world", false);
        planner.addReady(ChunkPos.asLong(100000, 100000), "shipyard", true);
        planner.addReady(ChunkPos.asLong(0, 0), "critical", false);
        planner.plan();
        assertEquals("critical", planner.payload(0));
        assertEquals("shipyard", planner.payload(1));
        assertEquals("world", planner.payload(2));
        assertFalse(planner.isCritical(1));
    }

    @Test
    void nonFiniteShipBoundsAreIgnored() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        planner.addShip(Double.NaN, 0, 16, 16, 0, 0, true);
        planner.addPlayer(8, 8);
        planner.addShip(0, 0, 16, 16, Double.NaN, Double.POSITIVE_INFINITY, true);
        assertTrue(planner.intersectsCritical(0, 0));
        assertFalse(planner.intersectsCritical(4, 4));
        assertEquals(0.0, planner.focusDistanceSq(0, 0));
    }

    @Test
    void clearResetsStateAndGrowthKeepsEntries() {
        final TerrainIngestionPlanner<String> planner = new TerrainIngestionPlanner<>();
        for (int i = 0; i < 20; i++) planner.addShip(i * 1000, 0, i * 1000 + 16, 16, 0, 0, i == 3);
        for (int i = 199; i >= 0; i--) planner.addReady(ChunkPos.asLong(i, 0), Integer.toString(i), false);
        planner.plan();
        assertEquals(200, planner.size());
        for (int i = 0; i < 4; i++) {
            assertTrue(planner.isCritical(i));
            final int x = ChunkPos.getX(planner.position(i));
            assertTrue(x >= 186 && x <= 189);
        }
        assertFalse(planner.isCritical(4));
        for (int i = 1; i < planner.size(); i++) {
            if (planner.isCritical(i - 1)) continue;
            assertTrue(planner.focusDistanceSq(ChunkPos.getX(planner.position(i - 1)), 0)
                <= planner.focusDistanceSq(ChunkPos.getX(planner.position(i)), 0));
        }
        planner.clear();
        assertEquals(0, planner.size());
        assertFalse(planner.intersectsCritical(0, 0));
        assertEquals(Double.POSITIVE_INFINITY, planner.focusDistanceSq(0, 0));
    }
}
