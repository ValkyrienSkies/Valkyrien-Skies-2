package org.valkyrienskies.mod.common.render.light;

import com.mojang.blaze3d.platform.GlStateManager;
import java.util.BitSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.joml.Matrix4d;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBic;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.ShipImage;

public final class ShipShadowRenderer {
    private static final ShipShadowInstances INSTANCES = new ShipShadowInstances();
    private static final ShipShadowMap MAP = new ShipShadowMap();
    private static final ShipShadowMapLayout LAYOUT = new ShipShadowMapLayout();
    private static final ShipShadowFrame FRAME = new ShipShadowFrame();
    private record Geometry(List<AABBd> boxes, boolean dynamic, AABBd bounds) { }
    private static final ShipGeometryCache<Geometry> GEOMETRY = new ShipGeometryCache<>();
    private static int count;
    private static boolean ready;
    private static ClientLevel currentLevel;

    private ShipShadowRenderer() {
    }

    public static void prepare(final ClientLevel level) {
        if (currentLevel != level) {
            delete();
            currentLevel = level;
        }
        // The flood's sky channel shades whatever ships cover from the sky exactly as vanilla's sky light would, so
        // the shadow map would only darken the same places twice -- and its soft edge spilled past every ship's
        // footprint as a ring vanilla never draws. It stays as the fallback where there is no compute flood.
        if (level == null || !castsShadows() || !level.dimensionType().hasSkyLight()) {
            delete();
            currentLevel = level;
            return;
        }
        GEOMETRY.beginFrame(level);
        if (VsDynamicLight.isSkyFlooded()) {
            // Entities still need to know what is above them, see covers. Their light is worked out on the CPU, where the
            // flood is out of reach.
            deleteMap();
            return;
        }
        double minY = level.getMinBuildHeight() - 64.0;
        double maxY = level.getMaxBuildHeight();
        FRAME.begin();
        final String dimension = VSGameUtilsKt.getDimensionId(level);
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension())) continue;
            final Geometry geometry = geometry(level, ship);
            if (geometry.bounds() == null || geometry.boxes().isEmpty()) continue;
            for (final ShipImage image : ShipImage.of(level, ship)) {
                final AABBd bounds = FRAME.add(ship.getId(), geometry.boxes(), geometry.bounds(), image.shipToWorld(),
                    image.planes());
                minY = Math.min(minY, bounds.minY);
                maxY = Math.max(maxY, bounds.maxY);
            }
        }
        GEOMETRY.endFrame();
        final boolean frameChanged = FRAME.finish();
        final var minecraft = Minecraft.getInstance();
        final var camera = ShipRenderViews.getCameraPosition();
        final double oldX = LAYOUT.originX, oldY = LAYOUT.originY, oldZ = LAYOUT.originZ;
        final boolean layoutChanged = LAYOUT.update(camera.x, camera.y, camera.z, minY, maxY,
            minecraft.options.getEffectiveRenderDistance());
        final boolean originChanged = oldX != LAYOUT.originX || oldY != LAYOUT.originY || oldZ != LAYOUT.originZ;
        if (!frameChanged && !layoutChanged && ready) return;
        if (!frameChanged && !originChanged && ready) {
            MAP.renderLocal(null, null, count, LAYOUT, INSTANCES.maxCuts());
            return;
        }
        final boolean geometryChanged = FRAME.geometryChanged() || !ready;
        INSTANCES.update(FRAME.entries(), geometryChanged, LAYOUT);
        count = INSTANCES.count();
        if (count == 0) {
            INSTANCES.clear();
            MAP.close();
            ready = false;
            return;
        }
        MAP.renderLocal(geometryChanged ? INSTANCES.boxes() : null, INSTANCES.transforms(), count, LAYOUT,
            INSTANCES.maxCuts());
        ready = true;
    }

    public static void invalidate(final long shipId) {
        GEOMETRY.invalidate(shipId);
    }

    private static Geometry geometry(final ClientLevel level, final ClientShip ship) {
        return GEOMETRY.get(ship.getId(), ship.getShipAABB(), ship.getActiveChunksSet(), level.getGameTime(),
            Geometry::dynamic, () -> collectGeometry(level, ship));
    }

    /** Whether ships shade the entities below them, whichever way the terrain gets its shadows. */
    static boolean shadesEntities() {
        return currentLevel != null && castsShadows() && (ready || VsDynamicLight.isSkyFlooded())
            && currentLevel.dimensionType().hasSkyLight();
    }

    /** Whether a ship is above a point of the world. */
    static boolean covers(final double x, final double y, final double z) {
        if (!shadesEntities()) return false;
        if (!VsDynamicLight.isSkyFlooded()) return FRAME.covers(x, y, z);
        // Only the ships above an entity have their boxes collected here: nothing else needs them while the flood is on.
        final String dimension = VSGameUtilsKt.getDimensionId(currentLevel);
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(currentLevel).getLoadedShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension())
                || !isBelow(ShipImage.bounds(currentLevel, ship), x, y, z)) continue;
            final List<AABBd> boxes = geometry(currentLevel, ship).boxes();
            for (final ShipImage image : ShipImage.of(currentLevel, ship)) {
                if (isBelow(image.bounds(), x, y, z) && ShipShadowFrame.covers(boxes,
                    image.shipToWorld().invertAffine(new Matrix4d()), image.planes(), x, y, z)) return true;
            }
        }
        return false;
    }

    private static boolean isBelow(final AABBdc box, final double x, final double y, final double z) {
        return box != null && x >= box.minX() && x <= box.maxX() && z >= box.minZ() && z <= box.maxZ() && y < box.maxY();
    }

    static List<AABBd> collect(final LevelAccessor level, final ClientShip ship) {
        return collectGeometry(level, ship).boxes();
    }

    private static Geometry collectGeometry(final LevelAccessor level, final ClientShip ship) {
        final AABBic bounds = ship.getShipAABB();
        if (bounds == null) return new Geometry(List.of(), false, null);
        final List<AABBi> full = new ArrayList<>();
        final List<AABBd> partial = new ArrayList<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        final boolean[] dynamic = {false};
        ship.getActiveChunksSet().forEach((cx, cz) -> {
            final var chunk = level.getChunk(cx, cz,
                ChunkStatus.FULL, false);
            if (chunk == null) return;
            for (int sy = Math.max(level.getMinSection(), bounds.minY() >> 4);
                sy <= Math.min(level.getMaxSection() - 1, (bounds.maxY() - 1) >> 4); sy++) {
                final var section = chunk.getSection(chunk.getSectionIndex(sy << 4));
                if (section.hasOnlyAir()) continue;
                final BitSet cells = new BitSet(4096);
                for (int y = Math.max(bounds.minY(), sy << 4); y < Math.min(bounds.maxY(), (sy + 1) << 4); y++)
                    for (int z = Math.max(bounds.minZ(), cz << 4); z < Math.min(bounds.maxZ(), (cz + 1) << 4); z++)
                        for (int x = Math.max(bounds.minX(), cx << 4); x < Math.min(bounds.maxX(), (cx + 1) << 4); x++) {
                            pos.set(x, y, z);
                            final BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                            // Keep the tick refresh for shapes that can depend on the world.
                            if (state.getBlock().hasDynamicShape()
                                || !state.getBlock().getClass().getName().startsWith("net.minecraft.")) {
                                dynamic[0] = true;
                            }
                            if (state.isAir() || (!state.canOcclude() && state.getLightBlock(level, pos) < 15)) continue;
                            final var shape = state.getShape(level, pos);
                            if (Block.isShapeFullBlock(shape)) {
                                cells.set(((y & 15) * 16 + (z & 15)) * 16 + (x & 15));
                            } else {
                                for (final var box : shape.toAabbs()) {
                                    partial.add(new AABBd(box.minX + x, box.minY + y, box.minZ + z,
                                        box.maxX + x, box.maxY + y, box.maxZ + z));
                                }
                            }
                        }
                for (final AABBi box : ShipShadowBoxes.merge(cells, 16, 16, 16, Integer.MAX_VALUE)) {
                    full.add(new AABBi(box.minX + (cx << 4), box.minY + (sy << 4), box.minZ + (cz << 4),
                        box.maxX + (cx << 4), box.maxY + (sy << 4), box.maxZ + (cz << 4)));
                }
            }
        });
        final List<AABBi> boxes = ShipShadowBoxes.joinSections(full, Integer.MAX_VALUE);
        final List<AABBd> result = new ArrayList<>(boxes.size() + partial.size());
        for (final AABBi box : boxes) result.add(new AABBd(
            box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        result.addAll(partial);
        final AABBd shapeBounds = result.isEmpty() ? null : new AABBd(result.get(0));
        if (shapeBounds != null) for (final AABBd box : result) {
            shapeBounds.minX = Math.min(shapeBounds.minX, box.minX);
            shapeBounds.minY = Math.min(shapeBounds.minY, box.minY);
            shapeBounds.minZ = Math.min(shapeBounds.minZ, box.minZ);
            shapeBounds.maxX = Math.max(shapeBounds.maxX, box.maxX);
            shapeBounds.maxY = Math.max(shapeBounds.maxY, box.maxY);
            shapeBounds.maxZ = Math.max(shapeBounds.maxZ, box.maxZ);
        }
        return new Geometry(result, dynamic[0], shapeBounds);
    }

    /** Whether the settings call for the shadow map, so that chunk programs have to read it (VS_SHIP_SHADOW_MAP). */
    public static boolean isInUse() {
        return castsShadows() && !VsDynamicLight.isSkyFlooded();
    }

    private static boolean castsShadows() {
        return VSGameConfig.CLIENT.getShipShadows() && VSGameConfig.CLIENT.getShipShadowStrength() > 0.0;
    }

    public static boolean isActive() {
        return castsShadows() && ready && !VsDynamicLight.isSkyFlooded();
    }

    public static void bind(final ShipShadowUniforms uniforms) {
        bindCached(uniforms.shadowStrength, uniforms.softness, uniforms.blurGrowth,
            uniforms.map, uniforms.compare, uniforms.enabled, uniforms.origin, uniforms.height, uniforms.cascades,
            GlStateManager._getActiveTexture() - GL13.GL_TEXTURE0);
    }

    public static void bindCachedOnUnitZero(
        final int uShadowStrength,
        final int uSoftness, final int uBlurGrowth,
        final int uMap, final int uCompare, final int uEnabled,
        final int uOrigin, final int uHeight, final int uCascades) {
        bindCached(uShadowStrength, uSoftness, uBlurGrowth,
            uMap, uCompare, uEnabled, uOrigin, uHeight, uCascades, 0);
    }

    private static void bindCached(
        final int uShadowStrength,
        final int uSoftness, final int uBlurGrowth,
        final int uMap, final int uCompare, final int uEnabled,
        final int uOrigin, final int uHeight, final int uCascades,
        final int activeTextureUnit) {
        // The flood's sky channel shades what ships cover from the sky already, so a shadow map on top of it
        // darkens the same places twice.
        final boolean enabled = VSGameConfig.CLIENT.getShipShadows() && ready && !VsDynamicLight.isSkyFlooded();
        if (uShadowStrength >= 0) {
            GL20.glUniform1f(uShadowStrength, enabled ? (float) VSGameConfig.CLIENT.getShipShadowStrength() : 0.0f);
        }
        if (uSoftness >= 0) {
            GL20.glUniform1f(uSoftness, (float) VSGameConfig.CLIENT.getShipShadowSoftness());
        }
        if (uBlurGrowth >= 0) {
            GL20.glUniform1f(uBlurGrowth, (float) VSGameConfig.CLIENT.getShipShadowBlurGrowth());
        }
        MAP.bindCached(LAYOUT, enabled, uMap, uCompare, uEnabled, uOrigin, uHeight, uCascades, activeTextureUnit);
    }

    private static void deleteMap() {
        MAP.close();
        count = 0;
        ready = false;
        INSTANCES.clear();
        FRAME.clear();
    }

    public static void delete() {
        deleteMap();
        currentLevel = null;
        GEOMETRY.clear();
    }
}
