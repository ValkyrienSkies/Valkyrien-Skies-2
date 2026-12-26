package org.valkyrienskies.mod.compat.sodium.shader;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.slf4j.LoggerFactory;

/**
 * How long the GPU takes for each step of the light flood, for -Dvs.floodtrace: every some hundred frames, the average of
 * each step over the frames it ran in and over all of them. The answers are read frames later, so asking stalls nothing.
 */
final class VsGpuTimes {
    private static final int FRAMES = 300;

    private record Step(String name, int from, int to) { }

    private final ArrayDeque<Step> open = new ArrayDeque<>();
    /** By step: nanoseconds, and how many times it ran. */
    private final Map<String, long[]> totals = new LinkedHashMap<>();
    private int last;
    private int frames;

    void begin() {
        last = stamp();
    }

    /** What ran since the last call, or since {@link #begin}. */
    void step(final String name) {
        final int now = stamp();
        open.add(new Step(name, last, now));
        last = now;
    }

    void frame() {
        while (!open.isEmpty() && GL15.glGetQueryObjecti(open.peek().to, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            final Step step = open.poll();
            final long[] total = totals.computeIfAbsent(step.name, k -> new long[2]);
            total[0] += GL33.glGetQueryObjecti64(step.to, GL15.GL_QUERY_RESULT)
                - GL33.glGetQueryObjecti64(step.from, GL15.GL_QUERY_RESULT);
            total[1]++;
            // The end of this one is the start of the next, unless that begins anew.
            if (open.isEmpty() || open.peek().from != step.to) GL15.glDeleteQueries(step.to);
            GL15.glDeleteQueries(step.from);
        }
        if (++frames < FRAMES) return;
        final StringBuilder line = new StringBuilder();
        totals.forEach((name, total) -> line.append(String.format(java.util.Locale.ROOT, " %s=%.2f (%.2f a frame)", name,
            total[0] / 1.0e6 / Math.max(1L, total[1]), total[0] / 1.0e6 / FRAMES)));
        if (!totals.isEmpty()) LoggerFactory.getLogger("VS2-floodtrace").info("gpu ms:{}", line);
        totals.clear();
        frames = 0;
    }

    private static int stamp() {
        final int query = GL15.glGenQueries();
        GL33.glQueryCounter(query, GL33.GL_TIMESTAMP);
        return query;
    }
}
