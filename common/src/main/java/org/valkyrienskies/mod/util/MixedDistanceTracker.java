package org.valkyrienskies.mod.util;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.StackWalker.StackFrame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;

public final class MixedDistanceTracker {
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Path LOG = Path.of("logs", "valkyrienskies-mixed-distances.log");
    private static final Set<String> REPORTED = new HashSet<>();
    private static final int MAX_CALLERS = 1024;
    private static volatile boolean enabled;

    private MixedDistanceTracker() {
    }

    public static void enable() {
        enabled = true;
    }

    public static void check(final double x, final double z, final double otherX, final double otherZ) {
        if (!enabled || !Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(otherX) || !Double.isFinite(otherZ)) {
            return;
        }
        if (inShipyard(x, z) == inShipyard(otherX, otherZ)) {
            return;
        }

        WALKER.walk(frames -> frames.filter(MixedDistanceTracker::isCaller).findFirst())
            .ifPresent(MixedDistanceTracker::report);
    }

    private static boolean inShipyard(final double x, final double z) {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion((int) Math.floor(x / 16), (int) Math.floor(z / 16));
    }

    private static boolean isCaller(final StackFrame frame) {
        final Class<?> type = frame.getDeclaringClass();
        return type != MixedDistanceTracker.class && type != Vec3.class && type != Vec3i.class
            && type != BlockPos.class && type != AABB.class;
    }

    private static synchronized void report(final StackFrame frame) {
        final String caller = frame.getClassName() + "." + frame.getMethodName() + frame.getDescriptor()
            + " (" + frame.getFileName() + ":" + frame.getLineNumber() + ")";
        if (!enabled || !REPORTED.add(caller)) {
            return;
        }
        try {
            Files.createDirectories(LOG.getParent());
            Files.writeString(LOG, caller + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (REPORTED.size() >= MAX_CALLERS) {
                enabled = false;
            }
        } catch (final IOException | SecurityException e) {
            enabled = false;
            LogUtils.getLogger().warn("Unable to write mixed distance checks to {}", LOG, e);
        }
    }
}
