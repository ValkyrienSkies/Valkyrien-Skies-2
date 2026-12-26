import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipOccluderList;

/**
 * Offline timing of VsShipOccluderList's per-frame directory and crowd-grid build while the jenga tower
 * scatters (autotest/jenga_move.txt), with a checksum of everything it writes so two versions can be proven
 * to produce the same bytes. No game client, no GPU: the upload that follows is not timed.
 *
 * <p>Each piece's three voxels are appended the way VsGpuLightFlood does (world-space centres, the ship's
 * rotation, one run per ship), then the private writeDirectory runs; that is the whole of the CPU work
 * upload() does when anything moved. Which version runs is decided by the classpath (run_occluders.sh).
 *
 * <pre>usage: OccluderGridHarness &lt;label&gt; &lt;speed b/s&gt; &lt;crc file&gt; [fps=150] [seconds=15] [seed=1]</pre>
 */
public final class OccluderGridHarness {
    public static void main(final String[] a) throws Exception {
        final String label = a[0];
        final double speed = Double.parseDouble(a[1]);
        final Path crcFile = Path.of(a[2]);
        final int fps = a.length > 3 ? Integer.parseInt(a[3]) : 150;
        final double seconds = a.length > 4 ? Double.parseDouble(a[4]) : 15.0;
        final long seed = a.length > 5 ? Long.parseLong(a[5]) : 1L;

        run(speed, fps, Math.min(4.0, seconds), seed + 1000, null, null);  // JIT warm-up
        final double[] micros = new double[(int) Math.round((Scene.RELEASE + seconds) * fps)];
        final long[] crcs = new long[micros.length];
        final int[] maxEntries = new int[1];
        run(speed, fps, seconds, seed, micros, crcs, maxEntries);

        final StringBuilder lines = new StringBuilder();
        final CRC32 all = new CRC32();
        for (final long c : crcs) {
            lines.append(Long.toHexString(c)).append('\n');
            all.update(Long.toString(c).getBytes());
        }
        Files.writeString(crcFile, lines);
        final double[] sorted = micros.clone();
        Arrays.sort(sorted);
        double total = 0;
        for (final double v : micros) total += v;
        final int n = sorted.length;
        System.out.printf(Locale.ROOT,
            "%s speed=%.0f b/s frames=%d | writeDirectory us: mean %.0f p50 %.0f p99 %.0f max %.0f | "
                + "largest directory+grid %d KB | output crc %08x%n",
            label, speed, n, total / n, sorted[n / 2], sorted[(int) (n * 0.99)], sorted[n - 1],
            maxEntries[0] / 1024, all.getValue());
    }

    static void run(final double speed, final int fps, final double seconds, final long seed,
        final double[] micros, final long[] crcs) throws Exception {
        run(speed, fps, seconds, seed, micros, crcs, new int[1]);
    }

    static void run(final double speed, final int fps, final double seconds, final long seed,
        final double[] micros, final long[] crcs, final int[] maxEntries) throws Exception {
        final VsShipOccluderList list = new VsShipOccluderList();
        final Method writeDirectory = VsShipOccluderList.class.getDeclaredMethod("writeDirectory");
        writeDirectory.setAccessible(true);
        final Field arena = field("arenaPtr"), count = field("count"), texels = field("directoryTexels");

        final Scene scene = new Scene(speed, seed);
        final double[] rot = new double[9], centre = new double[3];
        final int frames = (int) Math.round((Scene.RELEASE + seconds) * fps);
        final CRC32 crc = new CRC32();
        for (int f = 0; f < frames; f++) {
            final double t = Scene.moving(f / (double) fps);
            list.beginFrame();
            for (int i = 0; i < Scene.PIECES; i++) {
                scene.pose(i, t, rot, centre);
                final double[] m = scene.motion[i];
                final double half = m[6] * t * 0.5, s = Math.sin(half);
                final float qx = (float) (m[3] * s), qy = (float) (m[4] * s), qz = (float) (m[5] * s);
                final float qw = (float) Math.cos(half);
                final boolean alongX = scene.pieces[i][3] > 1.0;
                final int index = list.indexForShip(1000L + i);
                for (int v = -1; v <= 1; v++) {
                    final double ox = alongX ? v : 0, oz = alongX ? 0 : v;
                    list.appendOccluder(centre[0] + rot[0] * ox + rot[2] * oz,
                        centre[1] + rot[3] * ox + rot[5] * oz,
                        centre[2] + rot[6] * ox + rot[8] * oz, index, qx, qy, qz, qw);
                }
            }
            final long a = System.nanoTime();
            writeDirectory.invoke(list);
            final long b = System.nanoTime();
            if (micros != null) {
                micros[f] = (b - a) / 1e3;
                final long base = arena.getLong(list) + (long) count.getInt(list) * 32;
                crc.reset();
                crc.update(MemoryUtil.memByteBuffer(base, texels.getInt(list) * 16));
                crcs[f] = crc.getValue();
                maxEntries[0] = Math.max(maxEntries[0], texels.getInt(list) * 16);
            }
        }
        list.delete();
    }

    private static Field field(final String name) throws Exception {
        final Field f = VsShipOccluderList.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
