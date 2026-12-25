package org.valkyrienskies.mod.mixin.feature.shipyard_entities;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.SectionPos;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.event.RegisteredListener;
import org.valkyrienskies.core.impl.hooks.VSEvents.ShipLoadEventClient;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext.ProjectedBox;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.mixinducks.world.OfLevel;
import org.valkyrienskies.mod.mixinducks.world.OfShip;
import org.valkyrienskies.mod.util.BugFixUtil;

@Mixin(EntitySectionStorage.class)
public abstract class MixinEntitySectionStorage implements OfLevel {

    @Shadow @Final private Long2ObjectMap<EntitySection<Entity>> sections;

    @Shadow
    public abstract void forEachAccessibleNonEmptySection(AABB aABB, AbortableIterationConsumer<EntitySection<?>> abortableIterationConsumer);

    @Unique
    private Level level;

    @Override
    public Level getLevel() {
        return level;
    }

    @Override
    public void setLevel(final Level level) {
        this.level = level;
    }

    @Unique
    private final ConcurrentHashMap<Long, EntitySection<Entity>> delayedSections = new ConcurrentHashMap<>();

    @Unique
    private RegisteredListener vs$shipLoadListener;

    @Unique
    private void vs$awaitShip(final long key, final EntitySection<Entity> section) {
        delayedSections.put(key, section);
        if (vs$shipLoadListener != null) return;

        final var storage = new WeakReference<>(this);
        vs$shipLoadListener = ShipLoadEventClient.Companion.on((event, registration) -> {
            final var target = storage.get();
            if (target == null) registration.unregister();
            else target.handleShipLoad(event);
        });
    }

    @Unique
    private void vs$stopWaitingIfEmpty() {
        if (vs$shipLoadListener != null && delayedSections.isEmpty()) {
            vs$shipLoadListener.unregister();
            vs$shipLoadListener = null;
        }
    }

    @Unique
    private void handleShipLoad(final ShipLoadEventClient event) {
        delayedSections.entrySet().removeIf(
            entry -> {
                final Long l = entry.getKey();
                final EntitySection<Entity> section = entry.getValue();
                if(VSGameUtilsKt.getShipManagingPos(level, SectionPos.x(l), SectionPos.z(l)) == event.getShip()) {
                    ((OfShip) section).setShip(event.getShip());
                    return true;
                }
                return false;
            }
        );
        vs$stopWaitingIfEmpty();
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private void vs$forgetSection(final long key, final CallbackInfo ci) {
        if (delayedSections.remove(key) != null) vs$stopWaitingIfEmpty();
    }

    @Inject(method = "createSection", at = @At("RETURN"))
    void onSectionCreate(final long l, final CallbackInfoReturnable<EntitySection<Entity>> cir) {
        final var ship = VSGameUtilsKt.getShipManagingPos(level, SectionPos.x(l), SectionPos.z(l));
        if (level.isClientSide && ship == null && VSGameUtilsKt.isChunkInShipyard(level, SectionPos.x(l), SectionPos.z(l))) {
            vs$awaitShip(l, cir.getReturnValue());
        }
        ((OfShip) cir.getReturnValue()).setShip(ship);
    }

    @ModifyVariable(method = "forEachAccessibleNonEmptySection", at = @At("HEAD"), argsOnly = true)
    private AbortableIterationConsumer<EntitySection<?>> vs$onlyNativeOwner(
        AbortableIterationConsumer<EntitySection<?>> consumer, AABB box) {
        if (!ShipyardEntityQueryContext.isShipSpaceQuery(box)) return consumer;
        return section -> {
            var ship = ((OfShip) section).getShip();
            return ShipyardEntityQueryContext.acceptsSection(box, ship == null ? null : ship.getId())
                ? consumer.accept(section) : AbortableIterationConsumer.Continuation.CONTINUE;
        };
    }

    @Inject(method = "forEachAccessibleNonEmptySection", at = @At("HEAD"), cancellable = true)
    void shipSections(final AABB aABB, final AbortableIterationConsumer<EntitySection<?>> abortableIterationConsumer,
        final CallbackInfo ci) {

        final boolean finite = Double.isFinite(aABB.getSize());
        if (!finite || BugFixUtil.INSTANCE.isCollisionBoxTooBig(aABB)) {
            ci.cancel();
            if (!finite && !ShipyardEntityQueryContext.isUnbounded(aABB)) return;
            final boolean worldOnly = ShipyardEntityQueryContext.isWorldOnlyQuery(aABB);
            for (final var section : sections.values()) {
                if (section.isEmpty() || !section.getStatus().isAccessible()) continue;
                if (worldOnly && ((OfShip) section).getShip() != null) continue;
                if (abortableIterationConsumer.accept(section).shouldAbort()) return;
            }
            return;
        }

        if (level == null || ShipyardEntityQueryContext.isShipSpaceQuery(aABB)
            || ShipyardEntityQueryContext.isWorldOnlyQuery(aABB)) return;

        final ProjectedBox source = aABB instanceof ProjectedBox box ? box : null;
        if (source != null && vs$visitShip(source.owner(), source.original(), abortableIterationConsumer)) {
            ci.cancel();
            return;
        }
        for (final var ship : VSGameUtilsKt.getShipsIntersecting(level, aABB)) {
            if (source != null && source.owner() == ship.getId()) continue;
            final var bounds = VectorConversionsMCKt.toJOML(aABB).transform(ship.getWorldToShip());
            if (!EntityShipCollisionUtils.mayShipIntersectLocalAabb(ship, bounds)) continue;
            if (vs$visitShip(ship.getId(), VectorConversionsMCKt.toMinecraft(bounds), abortableIterationConsumer)) {
                ci.cancel();
                return;
            }
        }
    }

    @Unique
    private boolean vs$visitShip(long owner, AABB box, AbortableIterationConsumer<EntitySection<?>> consumer) {
        final boolean[] aborted = {false};
        ShipyardEntityQueryContext.pushShipSpaceQuery(box, owner);
        try {
            forEachAccessibleNonEmptySection(box, section -> {
                final var result = consumer.accept(section);
                aborted[0] = result.shouldAbort();
                return result;
            });
        } finally {
            ShipyardEntityQueryContext.popShipSpaceQuery();
        }
        return aborted[0];
    }
}
