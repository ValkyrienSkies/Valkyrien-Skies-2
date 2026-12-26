package org.valkyrienskies.mod.common.render;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Matrix4dc;
import org.joml.Vector4dc;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;

/**
 * One place a ship shows up in the world this frame: where its transform puts it, or, while it goes through a portal, one
 * of its pieces, cut off at the portal. Whatever lights, shades or bounds a ship in the world has to go by these. The
 * ship's own transform and box only say where one of the pieces is, and know nothing of the cut.
 *
 * @param index   0 for a whole ship; the piece's place in the ship's list otherwise, the same for everyone in a frame
 * @param bounds  the world box of what is left of it, null for a whole ship that has none yet
 * @param planes  world-space cuts: a point is kept where {@code normal.dot(p) + w >= 0} for all of them
 */
public record ShipImage(int index, Matrix4dc shipToWorld, @Nullable AABBdc bounds, List<? extends Vector4dc> planes) {

    public static List<ShipImage> of(final ClientLevel level, final ClientShip ship) {
        final var pieces = NativeShipPieces.pieces(level, ship.getId());
        if (pieces.isEmpty()) {
            return List.of(new ShipImage(0, ship.getRenderTransform().getShipToWorld(), ship.getRenderAABB(), List.of()));
        }
        final String dimension = VSGameUtilsKt.getDimensionId(level);
        final List<ShipImage> images = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); i++) {
            final var piece = ShipPieceRenderFrames.rendered(pieces.get(i));
            if (!dimension.equals(piece.getDimensionId())) continue;
            images.add(new ShipImage(i, piece.getShipToWorld(), piece.getWorldBounds(), piece.getClippingPlanes()));
        }
        return images;
    }

    /** The world box around every place the ship shows up in, null when there is none. */
    @Nullable
    public static AABBdc bounds(final ClientLevel level, final ClientShip ship) {
        if (NativeShipPieces.pieces(level, ship.getId()).isEmpty()) return ship.getRenderAABB();
        AABBd all = null;
        for (final ShipImage image : of(level, ship)) {
            if (all == null) all = new AABBd(image.bounds);
            else all.union(image.bounds);
        }
        return all;
    }

    /** How many consecutive indices the ship's images take up. */
    public static int count(final ClientLevel level, final ClientShip ship) {
        return Math.max(1, NativeShipPieces.pieces(level, ship.getId()).size());
    }

    public boolean isCut() {
        return !planes.isEmpty();
    }

    /** Whether a point of the ship, in world coordinates, is on this side of every cut. */
    public boolean keeps(final double x, final double y, final double z) {
        for (int i = 0; i < planes.size(); i++) {
            final Vector4dc plane = planes.get(i);
            if (plane.x() * x + plane.y() * y + plane.z() * z + plane.w() < 0.0) return false;
        }
        return true;
    }

    /**
     * How much of a world-aligned box the cuts leave, 0 to 1: exact for one cut along the box's faces, and near enough for
     * others. It changes smoothly as a ship moves through, where asking for the box's centre alone would switch.
     */
    public double keptShare(final double x, final double y, final double z,
        final double sizeX, final double sizeY, final double sizeZ) {
        double share = 1.0;
        for (int i = 0; i < planes.size(); i++) {
            final Vector4dc plane = planes.get(i);
            final double width = Math.abs(plane.x()) * sizeX + Math.abs(plane.y()) * sizeY + Math.abs(plane.z()) * sizeZ;
            final double distance = plane.x() * x + plane.y() * y + plane.z() * z + plane.w();
            share = Math.min(share, width > 0.0 ? Math.max(0.0, 0.5 + distance / width) : distance < 0.0 ? 0.0 : 1.0);
        }
        return share;
    }
}
