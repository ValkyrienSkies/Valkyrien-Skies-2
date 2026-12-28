package org.valkyrienskies.mod.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.internal.world.VsiServerShipWorld;

class ServerShipLookupTest {
    @Test
    void serverLookupsHaveNoClientOverloads() {
        assertEquals(Set.of(List.of(ServerLevel.class)), signatures("getServerShipObjectWorld", VsiServerShipWorld.class));
        assertEquals(Set.of(
            List.of(ServerLevel.class, int.class, int.class),
            List.of(ServerLevel.class, Vec3i.class),
            List.of(ServerLevel.class, ChunkPos.class),
            List.of(ServerLevel.class, Vector3dc.class),
            List.of(ServerLevel.class, double.class, double.class, double.class)
        ), signatures("getLoadedServerShipManagingPos", LoadedServerShip.class));
    }

    private static Set<List<Class<?>>> signatures(final String name, final Class<?> result) {
        return Arrays.stream(VSGameUtilsKt.class.getDeclaredMethods())
            .filter(method -> method.getName().equals(name) && !method.isSynthetic())
            .map(method -> {
                assertTrue(Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers()));
                assertEquals(result, method.getReturnType());
                return Arrays.asList(method.getParameterTypes());
            })
            .collect(Collectors.toSet());
    }
}
