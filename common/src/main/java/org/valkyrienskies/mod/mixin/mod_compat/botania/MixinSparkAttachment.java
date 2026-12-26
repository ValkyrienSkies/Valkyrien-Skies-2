package org.valkyrienskies.mod.mixin.mod_compat.botania;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext;

@Pseudo
@Mixin(targets = {
    "vazkii.botania.common.block.block_entity.mana.ManaPoolBlockEntity",
    "vazkii.botania.common.block.block_entity.ManaEnchanterBlockEntity",
    "vazkii.botania.common.block.block_entity.TerrestrialAgglomerationPlateBlockEntity",
    "vazkii.botania.common.impl.corporea.CorporeaHelperImpl"
}, remap = false)
public abstract class MixinSparkAttachment {
    @WrapOperation(method = {"getAttachedSpark", "getSparkForBlock"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;"
            + "Ljava/util/function/Predicate;)Ljava/util/List;", remap = true), require = 0)
    private List<Entity> vs$attachedSparks(final Level level, final Class<Entity> type, final AABB box,
        final Predicate<Entity> predicate, final Operation<List<Entity>> original) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, box.getCenter());
        if (ship == null) {
            return original.call(level, type, box, predicate.and(entity -> VSGameUtilsKt.getShipManaging(entity) == null));
        }
        ShipyardEntityQueryContext.pushShipSpaceQuery(box, ship.getId());
        try {
            return original.call(level, type, box, predicate);
        } finally {
            ShipyardEntityQueryContext.popShipSpaceQuery();
        }
    }
}
