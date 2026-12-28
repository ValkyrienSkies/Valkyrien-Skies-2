package org.valkyrienskies.mod.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@Mod("valkyrienskies_tests")
@GameTestHolder("valkyrienskies_tests")
@PrefixGameTestTemplate(false)
public final class ForgeShipTests {
    @GameTest(template = "empty")
    public static void assemblyPreservesBlocks(final GameTestHelper helper) {
        ShipChecks.assemblyPreservesBlocks(helper);
    }

    @GameTest(template = "empty")
    public static void removingReweightedBlockPreservesMass(final GameTestHelper helper) {
        ShipChecks.removingReweightedBlockPreservesMass(helper);
    }

    @GameTest(template = "empty")
    public static void dismountReturnsToWorld(final GameTestHelper helper) {
        ShipChecks.dismountReturnsToWorld(helper);
    }

    @GameTest(template = "empty")
    public static void poisAreVisibleFromLandAndShip(final GameTestHelper helper) {
        ShipChecks.poisAreVisibleFromLandAndShip(helper);
    }

    @GameTest(template = "empty")
    public static void vdexSavesShipBlocks(final GameTestHelper helper) {
        ShipChecks.vdexSavesShipBlocks(helper);
    }

    @GameTest(template = "empty")
    public static void removingBridgeSeparatesShip(final GameTestHelper helper) {
        ShipChecks.removingBridgeSeparatesShip(helper);
    }

    @GameTest(template = "empty")
    public static void pathTargetsTopOfDeck(final GameTestHelper helper) {
        ShipChecks.pathTargetsTopOfDeck(helper);
    }

    @GameTest(template = "empty")
    public static void terrainMatchesBlockStates(final GameTestHelper helper) {
        ShipChecks.terrainMatchesBlockStates(helper);
    }

    @GameTest(template = "empty")
    public static void deletingShipClearsBlocks(final GameTestHelper helper) {
        ShipChecks.deletingShipClearsBlocks(helper);
    }
}
