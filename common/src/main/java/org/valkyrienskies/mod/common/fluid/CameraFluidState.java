package org.valkyrienskies.mod.common.fluid;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.internal.physics.VsiFluidFloodedVoxel;
import org.valkyrienskies.core.internal.physics.VsiFluidTopologySnapshot;
import org.valkyrienskies.core.internal.world.VsiClientShipWorld;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.MassDatapackResolver;

/** Point queries in the same interpolated space as the rendered fluid surfaces. */
public final class CameraFluidState {
    private CameraFluidState() {
    }

    public static Sample sample(
        final ClientLevel level, final Vec3 position, final FluidState vanilla,
        final boolean renderRetainedFog
    ) {
        if (!RenderSystem.isOnRenderThread()) {
            return sample(level, VSGameUtilsKt.getShipObjectWorld(level), position, vanilla, renderRetainedFog);
        }
        for (int i = 0; i < memoCount; i++) {
            if (MEMO_LEVEL[i] == level && MEMO_X[i] == position.x && MEMO_Y[i] == position.y
                && MEMO_Z[i] == position.z && MEMO_VANILLA[i] == vanilla && MEMO_FOG[i] == renderRetainedFog) {
                return MEMO_SAMPLE[i];
            }
        }
        final VsiClientShipWorld world = VSGameUtilsKt.getShipObjectWorld(level);
        final Sample result =
            sample(level, world, shipsNear(level, world, position), position, vanilla, renderRetainedFog);
        final int slot = memoCount < MEMO_SIZE ? memoCount++ : memoNext++ % MEMO_SIZE;
        MEMO_LEVEL[slot] = level;
        MEMO_X[slot] = position.x;
        MEMO_Y[slot] = position.y;
        MEMO_Z[slot] = position.z;
        MEMO_VANILLA[slot] = vanilla;
        MEMO_FOG[slot] = renderRetainedFog;
        MEMO_SAMPLE[slot] = result;
        return result;
    }

    private static final int MEMO_SIZE = 8;
    private static final ClientLevel[] MEMO_LEVEL = new ClientLevel[MEMO_SIZE];
    private static final double[] MEMO_X = new double[MEMO_SIZE];
    private static final double[] MEMO_Y = new double[MEMO_SIZE];
    private static final double[] MEMO_Z = new double[MEMO_SIZE];
    private static final FluidState[] MEMO_VANILLA = new FluidState[MEMO_SIZE];
    private static final boolean[] MEMO_FOG = new boolean[MEMO_SIZE];
    private static final Sample[] MEMO_SAMPLE = new Sample[MEMO_SIZE];
    private static int memoCount;
    private static int memoNext;

    private static final double NEAR_BUILD = 2.5;
    private static final double NEAR_REUSE = 2.0;
    private static final List<ClientShip> NEAR_SHIPS = new ArrayList<>();
    private static final AABBd NEAR_DOMAIN = new AABBd();
    private static ClientLevel nearLevel;
    private static double nearX, nearY, nearZ;

    private static List<ClientShip> shipsNear(final ClientLevel level, final VsiClientShipWorld world,
        final Vec3 position) {
        if (nearLevel == level && Math.abs(position.x - nearX) <= NEAR_REUSE
            && Math.abs(position.y - nearY) <= NEAR_REUSE && Math.abs(position.z - nearZ) <= NEAR_REUSE) {
            return NEAR_SHIPS;
        }
        nearLevel = level;
        nearX = position.x;
        nearY = position.y;
        nearZ = position.z;
        NEAR_SHIPS.clear();
        final double minX = nearX - NEAR_BUILD, minY = nearY - NEAR_BUILD, minZ = nearZ - NEAR_BUILD;
        final double maxX = nearX + NEAR_BUILD, maxY = nearY + NEAR_BUILD, maxZ = nearZ + NEAR_BUILD;
        for (final ClientShip ship : world.getLoadedShips()) {
            final AABBdc hull = ship.getRenderAABB();
            if (hull.minX() <= maxX && hull.maxX() >= minX && hull.minY() <= maxY && hull.maxY() >= minY
                && hull.minZ() <= maxZ && hull.maxZ() >= minZ) {
                NEAR_SHIPS.add(ship);
                continue;
            }
            // As ShipFluidCandidates.containsRenderedDomain, but for the box around the point.
            final var pair = world.getFluidGameplaySnapshot(ship.getId());
            final VsiFluidTopologySnapshot topology = pair == null ? null : pair.getTopology();
            if (topology == null || !topology.getEnabled() || !topology.getValid()) continue;
            final AABBdc bounds = ShipFluidCandidates.topologyBounds(world, ship.getId(), topology);
            if (bounds == null) continue;
            final AABBd domain = NEAR_DOMAIN.set(bounds).transform(ship.getRenderTransform().getShipToWorld());
            if (domain.minX <= maxX && domain.maxX >= minX && domain.minY <= maxY && domain.maxY >= minY
                && domain.minZ <= maxZ && domain.maxZ >= minZ) {
                NEAR_SHIPS.add(ship);
            }
        }
        return NEAR_SHIPS;
    }

    public static void clearFrameCache() {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        Arrays.fill(MEMO_LEVEL, null);
        Arrays.fill(MEMO_VANILLA, null);
        Arrays.fill(MEMO_SAMPLE, null);
        memoCount = 0;
        memoNext = 0;
        NEAR_SHIPS.clear();
        nearLevel = null;
    }

    static Sample sample(
        final ClientLevel level, final VsiClientShipWorld world, final Vec3 position,
        final FluidState vanilla, final boolean renderRetainedFog
    ) {
        return sample(level, world, world.getLoadedShips(), position, vanilla, renderRetainedFog);
    }

    private static Sample sample(
        final ClientLevel level, final VsiClientShipWorld world, final Iterable<? extends ClientShip> ships,
        final Vec3 position, final FluidState vanilla, final boolean renderRetainedFog
    ) {
        final Vector3d local = new Vector3d();
        FluidState shipBlockFluid = null;
        boolean dryDomain = false;
        boolean hiddenRetainedFluid = false;
        for (final ClientShip ship : ships) {
            final var pair = world.getFluidGameplaySnapshot(ship.getId());
            final boolean inHull = ship.getRenderAABB().containsPoint(position.x, position.y, position.z);
            // The simulation broadphase can miss a ship's interpolated position entirely.
            if (!inHull && !ShipFluidCandidates.containsRenderedDomain(world, ship, position, pair)) continue;
            ship.getRenderTransform().getWorldToShip().transformPosition(
                position.x, position.y, position.z, local
            );
            final int x = ShipFluidInteraction.floorToInt(local.x);
            final int y = ShipFluidInteraction.floorToInt(local.y);
            final int z = ShipFluidInteraction.floorToInt(local.z);
            final FloodedFluidClientCache.CachedSnapshot flooding =
                FloodedFluidClientCache.get(world, ship.getId(), pair);
            final VsiFluidFloodedVoxel voxel = flooding == null ? null : flooding.get(x, y, z);
            final int fluidId = voxel == null ? 0 : FluidVoxelGeometry.fluidAt(voxel, local.x - x, local.y - y, local.z - z, true);
            if (fluidId != 0) {
                final FlowingFluid fluid = MassDatapackResolver.INSTANCE.getFlowingFluid(fluidId, true);
                if (fluid != null) {
                    if (renderRetainedFog) return new Sample(fluid.defaultFluidState(), true, false);
                    hiddenRetainedFluid = true;
                    continue;
                }
            }
            final FluidTopologyClientCache.CachedSnapshot topology =
                FluidTopologyClientCache.get(world, ship.getId(), pair);
            if (topology != null && topology.get(x, y, z) != null &&
                FluidVoxelGeometry.contains(topology.get(x, y, z), local.x - x, local.y - y, local.z - z)) {
                dryDomain = true;
                continue;
            }
            if (inHull && vanilla.isEmpty() && shipBlockFluid == null) {
                final BlockPos block = new BlockPos(x, y, z);
                final FluidState fluid = level.getFluidState(block);
                if (!fluid.isEmpty() && local.y - y <= fluid.getHeight(level, block)) {
                    // Keep a hit when a later overlapping ship contains air.
                    shipBlockFluid = fluid;
                }
            }
        }
        if (hiddenRetainedFluid) return new Sample(Fluids.EMPTY.defaultFluidState(), false, false);
        if (dryDomain) return new Sample(Fluids.EMPTY.defaultFluidState(), false, true);
        if (shipBlockFluid != null) return new Sample(shipBlockFluid, true, false);
        return new Sample(vanilla, false, false);
    }

    public record Sample(FluidState fluid, boolean submergedInShip, boolean dryDomain) {
    }

    /** Camera-only grace, measured in game ticks rather than the number of render queries. */
    public static final class Grace {
        private WeakReference<ClientLevel> level = new WeakReference<>(null);
        private long lastTick = Long.MIN_VALUE;
        private long lastDryTick = Long.MIN_VALUE;

        public boolean suppress(final ClientLevel currentLevel, final boolean dry, final int graceTicks) {
            final long tick = currentLevel.getGameTime();
            if (level.get() != currentLevel || tick < lastTick) {
                clear();
                level = new WeakReference<>(currentLevel);
            }
            lastTick = tick;
            if (dry) lastDryTick = tick;
            return graceTicks > 0 && lastDryTick != Long.MIN_VALUE
                && tick - lastDryTick >= 0 && tick - lastDryTick < graceTicks;
        }

        public void clear() {
            level.clear();
            lastTick = Long.MIN_VALUE;
            lastDryTick = Long.MIN_VALUE;
        }
    }
}
