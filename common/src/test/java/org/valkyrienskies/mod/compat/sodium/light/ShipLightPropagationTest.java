package org.valkyrienskies.mod.compat.sodium.light;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ShipLightPropagationTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static LevelAccessor world(final boolean wall) {
        return (LevelAccessor) Proxy.newProxyInstance(LevelAccessor.class.getClassLoader(),
            new Class<?>[]{LevelAccessor.class}, (proxy, method, args) -> {
                if (!method.getName().equals("getBlockState")) throw new AssertionError(method);
                return (wall && ((BlockPos) args[0]).getX() == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState();
            });
    }

    @Test
    void lightCrossesBothEndsOfEachWordWithoutWrappingBetweenRows() {
        final var storage = new VsWorldFromShipLightStorage();
        try {
            storage.beginFrame();
            storage.seedEmitter(-64, 1, 0, 15);
            storage.seedEmitter(-15, -2, -1, 14);
            storage.seedEmitter(50, 3, 1, 12);
            storage.seedEmitter(-12, -2, 2, 7);
            storage.seedEmitter(-15, -2, -1, 3);
            storage.runQueuedBfs(world(false));
            storage.pruneUnused();

            final var pos = new BlockPos.MutableBlockPos();
            for (int y = -17; y <= 17; y++) {
                for (int z = -16; z <= 16; z++) {
                    for (int x = -79; x <= 62; x++) {
                        int expected = Math.max(0, 15 - Math.abs(x + 64) - Math.abs(y - 1) - Math.abs(z));
                        expected = Math.max(expected, 14 - Math.abs(x + 15) - Math.abs(y + 2) - Math.abs(z + 1));
                        expected = Math.max(expected, 12 - Math.abs(x - 50) - Math.abs(y - 3) - Math.abs(z - 1));
                        expected = Math.max(expected, 7 - Math.abs(x + 12) - Math.abs(y + 2) - Math.abs(z - 2));
                        assertEquals(expected, storage.getBlockLightAt(pos.set(x, y, z)), pos::toString);
                    }
                }
            }
        } finally {
            storage.delete();
        }
    }

    @Test
    void eachFloodSeesNewWallsAndClearsStaleLight() {
        final var storage = new VsWorldFromShipLightStorage();
        try {
            for (final boolean wall : new boolean[]{false, true, false}) {
                storage.beginFrame();
                storage.seedEmitter(-1, 8, 0, 15);
                storage.runQueuedBfs(world(wall));
                storage.pruneUnused();
                assertEquals(14, storage.getBlockLightAt(new BlockPos(-2, 8, 0)));
                assertEquals(wall ? 0 : 14, storage.getBlockLightAt(new BlockPos(0, 8, 0)));
                assertEquals(wall ? 0 : 13, storage.getBlockLightAt(new BlockPos(1, 8, 0)));
            }
        } finally {
            storage.delete();
        }
    }
}
