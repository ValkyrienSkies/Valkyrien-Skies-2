package org.valkyrienskies.mod.forge.mixin.compat.tfcambiental;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.FlyNodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.fluid.ShipFluidStateQueries;
import org.valkyrienskies.mod.common.pathfinding.NearbyShip;
import org.valkyrienskies.mod.common.pathfinding.NearbyShipsForPathfinding;
import org.valkyrienskies.mod.common.pathfinding.PathPerFrameRegistry;
import org.valkyrienskies.mod.common.pathfinding.PathfindStateCache;
import org.valkyrienskies.mod.common.pathfinding.PathfindingFrame;

@Pseudo
@Mixin(targets = "com.lumintorious.tfcambiental.api.EnvironmentalTemperatureProvider")
public interface MixinEnvironmentalTemperatureProvider {

    @Overwrite(remap = false)
    static boolean calculateEnclosure(final Player player, final int radius) {
        final BlockPos support = player.getOnPos();
        final BlockPos feet = VSGameUtilsKt.isBlockInShipyard(player.level(), support)
            ? player.blockPosition() : support.above();
        final BlockPos min = feet.offset(-radius, -radius, -radius);
        final BlockPos max = feet.offset(radius, 400, radius);
        final PathNavigationRegion region = new PathNavigationRegion(player.level(), min, max);
        final Bee guineaPig = new Bee(EntityType.BEE, player.level());
        guineaPig.setPos(player.getPosition(0.0F));
        guineaPig.setBaby(true);
        guineaPig.setPathfindingMalus(BlockPathTypes.TRAPDOOR, -1.0F);
        final FlyNodeEvaluator evaluator = new FlyNodeEvaluator();
        final PathFinder finder = new PathFinder(evaluator, 500);
        final Set<BlockPos> targets = Set.of(feet.atY(258));
        final NearbyShip[] ships = VSGameConfig.SERVER.getAiOnShips()
            ? NearbyShipsForPathfinding.collect(player.level(), min, max) : NearbyShipsForPathfinding.empty();
        final Path path;
        if (ships.length == 0) {
            path = finder.findPath(region, guineaPig, targets, 500.0F, 0, 12.0F);
        } else {
            final PathfindingFrame prior = PathfindingFrame.getCURRENT().get();
            final NearbyShip[] nearby = PathPerFrameRegistry.getNearbyShips();
            final PathfindingFrame frame = PathfindingFrame.World.INSTANCE;
            PathfindStateCache.reset();
            PathfindingFrame.getCURRENT().set(frame);
            PathPerFrameRegistry.setNearbyShips(ships);
            try (final var ignored = ShipFluidStateQueries.beginPath(player.level(), frame, ships)) {
                path = finder.findPath(region, guineaPig, targets, 500.0F, 0, 12.0F);
            } finally {
                PathfindingFrame.getCURRENT().set(prior);
                PathPerFrameRegistry.setNearbyShips(nearby);
                PathfindStateCache.reset();
            }
        }
        return path == null || path.getNodeCount() < 255 - feet.getY();
    }

}
