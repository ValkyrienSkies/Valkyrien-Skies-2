package org.valkyrienskies.mod.common.render.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector4d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.Test;

class ShipShadowFrameTest {
    @Test
    void skylightUsesTheCurrentRoofAndLeavesOpeningsClear() {
        final ShipShadowFrame frame = new ShipShadowFrame();
        final List<AABBd> boxes = List.of(new AABBd(-3, 1, -2, -1, 2, 2), new AABBd(1, 1, -2, 3, 2, 2));
        final AABBd bounds = new AABBd(-3, 1, -2, 3, 2, 2);
        final Matrix4d transform = new Matrix4d().translation(20, 100, 0);
        frame.begin();
        frame.add(3, boxes, bounds, transform, List.of());
        frame.finish();
        assertTrue(frame.covers(18, 99, 0));
        assertFalse(frame.covers(20, 99, 0));
        assertFalse(frame.covers(22, 103, 0));
        assertFalse(frame.covers(22, 90, 3));
        frame.begin();
        frame.add(3, boxes, bounds, transform.translation(10, 105, 0).rotateZ(Math.PI * 0.5).scale(2), List.of());
        assertTrue(frame.finish());
        assertFalse(frame.covers(18, 99, 0));
        assertTrue(frame.covers(7, 99, 0));
        assertFalse(frame.covers(7, 112, 0));
        assertFalse(frame.covers(11, 99, 0));
        frame.begin();
        assertTrue(frame.finish());
        assertFalse(frame.covers(7, 99, 0));
    }

    @Test
    void aCutShipOnlyCoversWhatIsLeftOfIt() {
        final ShipShadowFrame frame = new ShipShadowFrame();
        final List<AABBd> boxes = List.of(new AABBd(-3, 1, -2, 3, 2, 2));
        final Matrix4d transform = new Matrix4d().translation(20, 100, 0).scale(2);
        for (final boolean sideways : new boolean[] {true, false}) {
            frame.begin();
            // The boxes are at 102 to 104 in the world. Keep x above 20, then what is below 103.
            frame.add(3, boxes, boxes.get(0), transform, List.of(sideways ? new Vector4d(1, 0, 0, -20)
                : new Vector4d(0, -1, 0, 103)));
            frame.finish();
            assertEquals(!sideways, frame.covers(18, 99, 0));
            assertTrue(frame.covers(22, 99, 0));
            assertEquals(sideways, frame.covers(22, 103.5, 0));
        }
        frame.begin();
        frame.add(3, boxes, boxes.get(0), transform, List.of(new Vector4d(0, -1, 0, 101.5)));
        frame.finish();
        assertFalse(frame.covers(22, 99, 0));
    }

    @Test
    void shadowStrengthPreservesBlockLight() {
        final int packed = (240 << 16) | 80;
        assertEquals(packed, ShipEntityLighting.withShadow(packed, 0));
        assertEquals((144 << 16) | 80, ShipEntityLighting.withShadow(packed, 0.4));
        assertEquals(80, ShipEntityLighting.withShadow(packed, 1));
        assertEquals(176, ShipEntityLighting.withBlockLight(ShipEntityLighting.withShadow(packed, 1), 11));
    }
}
