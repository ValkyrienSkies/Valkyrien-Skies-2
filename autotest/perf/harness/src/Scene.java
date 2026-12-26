import java.util.Random;

/**
 * The jenga tower of autotest/jenga_move.txt as PerfTestCommand builds it (layers of three 3x1x1 pieces,
 * alternating direction, on the superflat ground at y = -60), and a model of it scattering.
 *
 * <p>The model is not the physics: after {@link #RELEASE} seconds each piece drifts in a random direction at a
 * random speed up to {@code speed} blocks/s and spins about a random axis at up to 2 rad/s, never colliding.
 */
final class Scene {
    static final int LAYERS = 20;
    static final int PIECES = LAYERS * 3;
    static final double RELEASE = 1.0;

    /** Per piece: centre x, y, z and unrotated half extents x, y, z. */
    final double[][] pieces = new double[PIECES][];
    /** Per piece: velocity x, y, z, unit spin axis x, y, z, spin rate (rad/s). */
    final double[][] motion = new double[PIECES][];

    Scene(final double speed, final long seed) {
        int n = 0;
        for (int y = 0; y < LAYERS; y++) {
            for (int i = 0; i < 3; i++) {
                pieces[n++] = (y % 2 == 0)
                    ? new double[] {i + 0.5, -60 + y + 0.5, 1.5, 0.5, 0.5, 1.5}
                    : new double[] {1.5, -60 + y + 0.5, i + 0.5, 1.5, 0.5, 0.5};
            }
        }
        final Random random = new Random(seed);
        for (int i = 0; i < PIECES; i++) {
            final double theta = random.nextDouble() * Math.PI * 2;
            final double up = random.nextDouble() * 2 - 1;
            final double v = speed * (0.3 + 0.7 * random.nextDouble());
            final double r = Math.sqrt(1 - up * up);
            final double ax = random.nextGaussian(), ay = random.nextGaussian(), az = random.nextGaussian();
            final double al = Math.sqrt(ax * ax + ay * ay + az * az);
            motion[i] = new double[] {v * r * Math.cos(theta), v * up, v * r * Math.sin(theta),
                ax / al, ay / al, az / al, 2.0 * random.nextDouble()};
        }
    }

    /** Seconds of motion at time {@code seconds} since the start. */
    static double moving(final double seconds) {
        return Math.max(0.0, seconds - RELEASE);
    }

    /** Piece i's rotation matrix (row-major 3x3) and centre at motion time t. */
    void pose(final int i, final double t, final double[] rot, final double[] centre) {
        final double[] p = pieces[i], m = motion[i];
        centre[0] = p[0] + m[0] * t;
        centre[1] = p[1] + m[1] * t;
        centre[2] = p[2] + m[2] * t;
        final double ang = m[6] * t;
        final double c = Math.cos(ang), s = Math.sin(ang), k = 1 - c;
        final double x = m[3], y = m[4], z = m[5];
        rot[0] = c + x * x * k;     rot[1] = x * y * k - z * s; rot[2] = x * z * k + y * s;
        rot[3] = y * x * k + z * s; rot[4] = c + y * y * k;     rot[5] = y * z * k - x * s;
        rot[6] = z * x * k - y * s; rot[7] = z * y * k + x * s; rot[8] = c + z * z * k;
    }

    /** Piece i's world AABB at motion time t (min xyz, max xyz): VS's ship render AABB. */
    void renderBox(final int i, final double t, final double[] out) {
        final double[] rot = new double[9], centre = new double[3];
        pose(i, t, rot, centre);
        final double[] p = pieces[i];
        for (int a = 0; a < 3; a++) {
            final double h = Math.abs(rot[a * 3]) * p[3] + Math.abs(rot[a * 3 + 1]) * p[4]
                + Math.abs(rot[a * 3 + 2]) * p[5];
            out[a] = centre[a] - h;
            out[a + 3] = centre[a] + h;
        }
    }
}
