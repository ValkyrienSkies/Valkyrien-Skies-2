package org.valkyrienskies.mod.common.render.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Matrix4d;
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
        frame.add(3, boxes, bounds, transform);
        frame.finish();
        assertTrue(frame.covers(18, 99, 0));
        assertFalse(frame.covers(20, 99, 0));
        assertFalse(frame.covers(22, 103, 0));
        assertFalse(frame.covers(22, 90, 3));
        frame.begin();
        frame.add(3, boxes, bounds, transform.translation(10, 105, 0).rotateZ(Math.PI * 0.5).scale(2));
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
    void searchHeightFollowsCastersInsideEachCascade() {
        final ShipShadowFrame frame = new ShipShadowFrame();
        final ShipShadowMapLayout layout = new ShipShadowMapLayout();
        final AABBd box = new AABBd(-1, 0, -1, 1, 1, 1);
        final List<AABBd> boxes = List.of(box);
        layout.update(0, 84, 0, -128, 320, 16);
        frame.begin();
        frame.add(1, boxes, box, new Matrix4d().translation(33, 63, 0));
        frame.add(2, boxes, box, new Matrix4d().translation(0, 104, 40));
        frame.add(3, boxes, box, new Matrix4d().translation(150, 145, 0));
        frame.finish();
        frame.updateCasterHeights(layout);
        assertEquals(-16, layout.cascades[3]);
        assertEquals(25, layout.cascades[7]);
        assertEquals(66, layout.cascades[11]);
        assertFalse(layout.update(0, 84, 0, -128, 320, 16));
        assertEquals(-16, layout.cascades[3]);
        frame.begin();
        frame.add(1, boxes, box, new Matrix4d().translation(0, 70, 0));
        frame.finish();
        frame.updateCasterHeights(layout);
        for (int i = 3; i < layout.cascades.length; i += 4) assertEquals(-9, layout.cascades[i]);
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
