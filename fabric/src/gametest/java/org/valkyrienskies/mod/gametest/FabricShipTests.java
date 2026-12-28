package org.valkyrienskies.mod.gametest;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

public final class FabricShipTests implements FabricGameTest {
    public static final String BATCH = "valkyrienskies";

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void assemblyPreservesBlocks(final GameTestHelper helper) {
        ShipChecks.assemblyPreservesBlocks(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void removingReweightedBlockPreservesMass(final GameTestHelper helper) {
        ShipChecks.removingReweightedBlockPreservesMass(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void dismountReturnsToWorld(final GameTestHelper helper) {
        ShipChecks.dismountReturnsToWorld(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void poisAreVisibleFromLandAndShip(final GameTestHelper helper) {
        ShipChecks.poisAreVisibleFromLandAndShip(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void vdexSavesShipBlocks(final GameTestHelper helper) {
        ShipChecks.vdexSavesShipBlocks(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void removingBridgeSeparatesShip(final GameTestHelper helper) {
        ShipChecks.removingBridgeSeparatesShip(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void pathTargetsTopOfDeck(final GameTestHelper helper) {
        ShipChecks.pathTargetsTopOfDeck(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void terrainMatchesBlockStates(final GameTestHelper helper) {
        ShipChecks.terrainMatchesBlockStates(helper);
    }

    @GameTest(batch = BATCH, template = EMPTY_STRUCTURE)
    public void deletingShipClearsBlocks(final GameTestHelper helper) {
        ShipChecks.deletingShipClearsBlocks(helper);
    }
}
