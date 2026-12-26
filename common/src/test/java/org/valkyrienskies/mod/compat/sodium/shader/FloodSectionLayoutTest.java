package org.valkyrienskies.mod.compat.sodium.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The flood's sections are laid out in Java, and the shaders that write and read them have the numbers written out. */
class FloodSectionLayoutTest {
    private static void assertConstant(final String file, final String name, final int bytesOrCount, final int divisor)
        throws IOException {
        try (var in = FloodSectionLayoutTest.class.getResourceAsStream("/assets/valkyrienskies/shaders/" + file)) {
            final var match = Pattern.compile("const u?int " + name + "\\s*=\\s*(\\d+)u?;")
                .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(match.find(), name + " in " + file);
            assertEquals(bytesOrCount / divisor, Integer.parseInt(match.group(1)), name + " in " + file);
        }
    }

    @Test
    void shadersHaveTheLayoutOfTheStorage() throws IOException {
        final String write = "compute/vs_light_common.glsl", read = "include/vs_flood_sections.glsl",
            ships = "include/vs_ship_shade.glsl";
        assertEquals(0, VsWorldFromShipLightStorage.SECTION_SIZE_BYTES % 4);
        assertConstant(write, "VS_FLOOD_SECTION_SIZE_INTS", VsWorldFromShipLightStorage.SECTION_SIZE_BYTES, 4);
        assertConstant(read, "VSF_SECTION_SIZE_INTS", VsWorldFromShipLightStorage.SECTION_SIZE_BYTES, 4);
        assertConstant(write, "VS_LOST_START_INTS", VsWorldFromShipLightStorage.LOST_START_BYTES, 4);
        assertConstant(ships, "VSF_LOST_START_INTS", VsWorldFromShipLightStorage.LOST_START_BYTES, 4);
    }
}
