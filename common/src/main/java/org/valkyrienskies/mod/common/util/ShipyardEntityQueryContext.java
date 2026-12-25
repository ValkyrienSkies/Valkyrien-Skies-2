package org.valkyrienskies.mod.common.util;

import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.world.phys.AABB;
import org.joml.primitives.AABBdc;

public final class ShipyardEntityQueryContext {

    public static final class ProjectedBox extends AABB {
        private final long owner;
        private final AABB local;

        public ProjectedBox(final long owner, final AABB local, final AABBdc world) {
            super(world.minX(), world.minY(), world.minZ(), world.maxX(), world.maxY(), world.maxZ());
            this.owner = owner;
            this.local = local;
        }

        public long owner() {
            return owner;
        }

        public AABB original() {
            return local;
        }

        public AABB localBounds(final long shipId) {
            return owner == shipId ? local : null;
        }
    }

    private record Query(AABB box, long owner) {}
    private static final ThreadLocal<Deque<Query>> SHIP_SPACE_QUERIES = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<AABB> WORLD_ONLY_QUERY = new ThreadLocal<>();

    private ShipyardEntityQueryContext() {
    }

    public static boolean isUnbounded(final AABB box) {
        return box.minX <= -Double.MAX_VALUE && box.minY <= -Double.MAX_VALUE && box.minZ <= -Double.MAX_VALUE
            && box.maxX >= Double.MAX_VALUE && box.maxY >= Double.MAX_VALUE && box.maxZ >= Double.MAX_VALUE;
    }

    public static boolean isShipSpaceQuery(final AABB aabb) {
        return find(aabb) != null;
    }

    private static Query find(AABB box) {
        for (Query query : SHIP_SPACE_QUERIES.get()) if (query.box == box) return query;
        return null;
    }

    public static boolean acceptsSection(AABB box, Long sectionOwner) {
        Query query = find(box);
        return query == null || sectionOwner != null && query.owner == sectionOwner;
    }

    public static boolean isWorldOnlyQuery(final AABB aabb) {
        return WORLD_ONLY_QUERY.get() == aabb;
    }

    public static void runWorldOnlyQuery(final AABB aabb, final Runnable query) {
        WORLD_ONLY_QUERY.set(aabb);
        try {
            query.run();
        } finally {
            WORLD_ONLY_QUERY.remove();
        }
    }

    public static void pushShipSpaceQuery(final AABB aabb, long owner) {
        SHIP_SPACE_QUERIES.get().push(new Query(aabb, owner));
    }

    public static void popShipSpaceQuery() {
        final Deque<Query> queries = SHIP_SPACE_QUERIES.get();
        queries.pop();
        if (queries.isEmpty()) {
            SHIP_SPACE_QUERIES.remove();
        }
    }
}
