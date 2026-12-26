import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipLightStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsWorldFromShipLightStorage;

/**
 * Offline measurement of the per-frame cost of the ship light storages while a jenga tower of ships
 * scatters (autotest/jenga_move.txt): no game client, no GPU.
 *
 * <p>Runs the real VsShipLightStorage and VsWorldFromShipLightStorage against a superflat world with a real
 * vanilla light engine, calling them per frame the way VsDynamicLight.populateLightSectionStorage and
 * VsGpuLightFlood.prepare do with the GPU flood on (dynamicShipLighting, shipsBlockWorldLight): world light
 * for every ship's render box and every flood region (render box + 15 blocks). Which code runs is decided by
 * the classpath: run.sh puts the pre-fix classes first for the "old" run.
 *
 * <p>CPU time is measured. GPU work cannot be without a GL context, so it is accounted in bytes from the
 * storages' own bookkeeping, following each version's upload code: the bytes uploaded from the CPU, the
 * bytes the GPU allocates, and the bytes copied on the GPU when a buffer moves to a bigger store.
 *
 * <p>The ships' motion is a model, not the physics: after release each piece drifts at a random speed up to
 * {@code speed} blocks/s and spins at up to 2 rad/s, never colliding. The real scatter is not known offline,
 * so run.sh sweeps the speed.
 *
 * <pre>usage: LightStallHarness &lt;label&gt; &lt;speed b/s&gt; [fps=150] [seconds=15] [seed=1]</pre>
 */
public final class LightStallHarness {
    static final int LIGHT_SECTION_BYTES = VsShipLightStorage.SECTION_SIZE_BYTES;
    /** Per flood slot: the world-from-ship section, light A, light B, occlusion, solid bitmap. */
    static final int FLOOD_SLOT_BYTES = VsWorldFromShipLightStorage.SECTION_SIZE_BYTES + 3 * 4096 * 4 + 128 * 4;
    static final int FLOOD_REACH = 15;

    public static void main(final String[] a) throws Exception {
        final String label = a[0];
        final double speed = Double.parseDouble(a[1]);
        final int fps = a.length > 2 ? Integer.parseInt(a[2]) : 150;
        final double seconds = a.length > 3 ? Double.parseDouble(a[3]) : 15.0;
        final long seed = a.length > 4 ? Long.parseLong(a[4]) : 1L;

        final boolean newCode = hasMethod(VsShipLightStorage.class, "resizeSectionsBuffer");
        final long t0 = System.nanoTime();
        HarnessLevel.bootstrap();
        final int radius = (int) Math.ceil((speed * seconds + 3 * Scene.LAYERS + FLOOD_REACH + 32) / 16.0) + 1;
        final HarnessLevel level = new HarnessLevel(radius);
        System.out.printf(Locale.ROOT, "# %s: %s code, %d x %d chunks, world built in %.1f s%n", label,
            newCode ? "new" : "old", 2 * radius + 1, 2 * radius + 1, (System.nanoTime() - t0) / 1e9);

        // JIT warm-up on throwaway storages and a different scatter, so the measured run is compiled code.
        run(level, newCode, speed, fps, Math.min(4.0, seconds), seed + 1000, null);
        final Stats stats = new Stats(fps);
        run(level, newCode, speed, fps, seconds, seed, stats);
        stats.print(label, speed);
    }

    static boolean hasMethod(final Class<?> c, final String name) {
        return Arrays.stream(c.getDeclaredMethods()).anyMatch(m -> m.getName().equals(name));
    }

    static void run(final HarnessLevel level, final boolean newCode, final double speed, final int fps,
        final double seconds, final long seed, final Stats stats) throws Exception {
        final VsShipLightStorage light = new VsShipLightStorage();
        final VsWorldFromShipLightStorage flood = new VsWorldFromShipLightStorage();
        flood.setGpuMode(true);
        final Probe lightProbe = new Probe(light);
        final Probe floodProbe = new Probe(flood);

        final Scene scene = new Scene(speed, seed);
        final int pieceCount = Scene.PIECES;
        final int frames = (int) Math.round((Scene.RELEASE + seconds) * fps);
        final double[] box = new double[6];
        final double[] regions = new double[pieceCount * 6];
        final double[] boxes = new double[pieceCount * 6];
        int lastLightCapacity = lightProbe.capacity();
        int lastFloodCapacity = floodProbe.capacity();
        int lastGpuSlots = 0;
        for (int f = 0; f < frames; f++) {
            final double t = Scene.moving(f / (double) fps);
            for (int i = 0; i < pieceCount; i++) {
                scene.renderBox(i, t, box);
                System.arraycopy(box, 0, boxes, i * 6, 6);
                regions[i * 6] = box[0] - FLOOD_REACH;
                regions[i * 6 + 1] = box[1] - FLOOD_REACH;
                regions[i * 6 + 2] = box[2] - FLOOD_REACH;
                regions[i * 6 + 3] = box[3] + FLOOD_REACH;
                regions[i * 6 + 4] = box[4] + FLOOD_REACH;
                regions[i * 6 + 5] = box[5] + FLOOD_REACH;
            }

            // VsGpuLightFlood.prepare: allocate the flood's sections, prune, size the GPU buffers.
            final long fa = System.nanoTime();
            flood.beginFrame();
            for (int i = 0; i < pieceCount; i++) {
                flood.ensureSectionsInAabb(level, regions[i * 6], regions[i * 6 + 1], regions[i * 6 + 2],
                    regions[i * 6 + 3], regions[i * 6 + 4], regions[i * 6 + 5]);
            }
            flood.pruneUnused();
            final long fb = System.nanoTime();

            // VsDynamicLight.populateLightSectionStorage.
            final LongOpenHashSet before = lightProbe.tracked();
            final long la = System.nanoTime();
            light.beginFrame();
            for (int i = 0; i < pieceCount; i++) {
                light.requestSectionsInAabb(level, boxes[i * 6], boxes[i * 6 + 1], boxes[i * 6 + 2],
                    boxes[i * 6 + 3], boxes[i * 6 + 4], boxes[i * 6 + 5]);
            }
            for (int i = 0; i < pieceCount; i++) {
                light.requestSectionsInAabb(level, regions[i * 6], regions[i * 6 + 1], regions[i * 6 + 2],
                    regions[i * 6 + 3], regions[i * 6 + 4], regions[i * 6 + 5]);
            }
            light.pruneUnused();
            final long lb = System.nanoTime();
            final int collected = lightProbe.countNew(before);

            // GPU-side bytes, following each version's upload code.
            final int lightCapacity = lightProbe.capacity();
            final int changedSections = lightProbe.takeChanged();
            long uploadBytes, allocBytes = 0, gpuCopyBytes = 0;
            if (lightCapacity != lastLightCapacity) {
                allocBytes += (long) lightCapacity * LIGHT_SECTION_BYTES;
                if (newCode) {
                    // resizeSectionsBuffer: copy the old store on the GPU, then upload what changed.
                    gpuCopyBytes += (long) lastLightCapacity * LIGHT_SECTION_BYTES;
                    uploadBytes = (long) changedSections * LIGHT_SECTION_BYTES;
                } else {
                    // glBufferData with the whole arena.
                    uploadBytes = (long) lightCapacity * LIGHT_SECTION_BYTES;
                }
            } else {
                uploadBytes = (long) changedSections * LIGHT_SECTION_BYTES;
            }
            final int floodCapacity = floodProbe.capacity();
            floodProbe.takeChanged();
            if (newCode) {
                flood.updateGpuSlots();
                final int slots = flood.gpuSlots();
                if (slots != lastGpuSlots) allocBytes += (long) slots * FLOOD_SLOT_BYTES;
                lastGpuSlots = slots;
            } else if (floodCapacity != lastFloodCapacity || f == 0) {
                allocBytes += (long) floodCapacity * FLOOD_SLOT_BYTES;
            }
            lastLightCapacity = lightCapacity;
            lastFloodCapacity = floodCapacity;

            if (stats != null) {
                stats.frame(f, t, (lb - la) / 1e6, (fb - fa) / 1e6, collected, light.trackedSectionCount(),
                    flood.trackedSectionCount(), uploadBytes, allocBytes, gpuCopyBytes, lightCapacity,
                    floodCapacity);
            }
        }
        light.delete();
        flood.delete();
    }

    /** Reads a storage's private bookkeeping (dev tool; the mod itself never reflects). */
    static final class Probe {
        private final Object target;
        private final Field capacity, changed, section2Index;
        Probe(final Object target) throws Exception {
            this.target = target;
            capacity = field("capacity");
            changed = field("changed");
            section2Index = field("section2Index");
        }
        private Field field(final String name) throws Exception {
            final Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }
        int capacity() throws Exception { return capacity.getInt(target); }
        /** Sections marked for upload since the last call; clears them, as upload() would. */
        int takeChanged() throws Exception {
            final BitSet bits = (BitSet) changed.get(target);
            final int n = bits.cardinality();
            bits.clear();
            return n;
        }
        LongOpenHashSet tracked() throws Exception {
            return new LongOpenHashSet(((Long2IntMap) section2Index.get(target)).keySet());
        }
        int countNew(final LongOpenHashSet before) throws Exception {
            int n = 0;
            for (final long key : ((Long2IntMap) section2Index.get(target)).keySet()) {
                if (!before.contains(key)) n++;
            }
            return n;
        }
    }

    static final class Stats {
        final int fps;
        final StringBuilder worst = new StringBuilder();
        final java.util.ArrayList<double[]> rows = new java.util.ArrayList<>();
        Stats(final int fps) { this.fps = fps; }

        void frame(final int f, final double t, final double lightMs, final double floodMs, final int collected,
            final int lightTracked, final int floodTracked, final long upload, final long alloc, final long copy,
            final int lightCap, final int floodCap) {
            rows.add(new double[] {f, t, lightMs, floodMs, collected, lightTracked, floodTracked, upload, alloc,
                copy, lightCap, floodCap});
        }

        void print(final String label, final double speed) {
            final double[] cpu = rows.stream().mapToDouble(r -> r[2] + r[3]).sorted().toArray();
            final int n = cpu.length;
            double total = 0;
            for (final double v : cpu) total += v;
            int collectedTotal = 0;
            double[] worstRow = rows.get(0);
            double[] maxUpload = rows.get(0), maxAlloc = rows.get(0);
            int maxCollected = 0;
            for (final double[] r : rows) {
                collectedTotal += (int) r[4];
                maxCollected = Math.max(maxCollected, (int) r[4]);
                if (r[2] + r[3] > worstRow[2] + worstRow[3]) worstRow = r;
                if (r[7] > maxUpload[7]) maxUpload = r;
                if (r[8] > maxAlloc[8]) maxAlloc = r;
            }
            final double[] last = rows.get(rows.size() - 1);
            System.out.printf(Locale.ROOT,
                "%s speed=%.0f b/s fps=%d frames=%d | CPU ms/frame: mean %.3f p50 %.3f p99 %.2f max %.2f | "
                    + "frames over 4 ms: %d, 8 ms: %d, 16 ms: %d%n",
                label, speed, fps, n, total / n, cpu[n / 2], cpu[(int) (n * 0.99)], cpu[n - 1],
                count(cpu, 4), count(cpu, 8), count(cpu, 16));
            System.out.printf(Locale.ROOT,
                "%s   worst frame t=%.2f s: light %.2f ms + flood %.2f ms, %d new world-light sections "
                    + "| new sections: %d total, at most %d in one frame%n",
                label, worstRow[1], worstRow[2], worstRow[3], (int) worstRow[4], collectedTotal, maxCollected);
            System.out.printf(Locale.ROOT,
                "%s   GPU: max upload %.1f MB in one frame (t=%.2f s) | max allocation %.1f MB in one frame "
                    + "(t=%.2f s, GPU copy %.1f MB) | end: %d world-light sections (capacity %d), %d flood "
                    + "sections (capacity %d)%n",
                label, maxUpload[7] / 1e6, maxUpload[1], maxAlloc[8] / 1e6, maxAlloc[1], maxAlloc[9] / 1e6,
                (int) last[5], (int) last[10], (int) last[6], (int) last[11]);
        }

        static int count(final double[] sorted, final double over) {
            int c = 0;
            for (final double v : sorted) if (v > over) c++;
            return c;
        }
    }
}
