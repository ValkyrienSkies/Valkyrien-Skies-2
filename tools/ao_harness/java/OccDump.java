import java.io.*;
import java.lang.reflect.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import org.joml.*;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipOccluderList;

/** Feeds a scene to the real VsShipOccluderList and dumps the buffer it would upload.
 *  stdin: "ship <idx> <qx> <qy> <qz> <qw> <ox> <oy> <oz>" then "c <x> <y> <z>" per solid cell (ship frame).
 *  The voxel centre is origin + q * (cell + 0.5), done in double like populateFromShip. */
public class OccDump {
    public static void main(String[] a) throws Exception {
        VsShipOccluderList list = new VsShipOccluderList();
        list.beginFrame();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        Quaterniond q = new Quaterniond(); Vector3d o = new Vector3d(); int ship = -1;
        float[] qf = new float[4];
        for (String line; (line = in.readLine()) != null; ) {
            String[] t = line.trim().split("\\s+");
            if (t[0].equals("ship")) {
                ship = Integer.parseInt(t[1]);
                q.set(Double.parseDouble(t[2]), Double.parseDouble(t[3]), Double.parseDouble(t[4]), Double.parseDouble(t[5]));
                o.set(Double.parseDouble(t[6]), Double.parseDouble(t[7]), Double.parseDouble(t[8]));
                // the same normalisation getNormalizedRotation does
                Matrix4d m = new Matrix4d().translation(o).rotate(q);
                Quaterniond qq = m.getNormalizedRotation(new Quaterniond());
                qf[0] = (float) qq.x; qf[1] = (float) qq.y; qf[2] = (float) qq.z; qf[3] = (float) qq.w;
                q.set(qq);
            } else if (t[0].equals("c")) {
                Vector3d p = new Vector3d(Double.parseDouble(t[1]) + 0.5, Double.parseDouble(t[2]) + 0.5, Double.parseDouble(t[3]) + 0.5);
                new Matrix4d().translation(o).rotate(q).transformPosition(p);
                list.appendOccluder(p.x, p.y, p.z, ship, qf[0], qf[1], qf[2], qf[3]);
            }
        }
        Method wd = VsShipOccluderList.class.getDeclaredMethod("writeDirectory"); wd.setAccessible(true);
        Field ap = VsShipOccluderList.class.getDeclaredField("arenaPtr"); ap.setAccessible(true);
        Field rc = VsShipOccluderList.class.getDeclaredField("runCount"); rc.setAccessible(true);
        Field rs = VsShipOccluderList.class.getDeclaredField("runSlot"); rs.setAccessible(true);
        int count = list.size();
        if (count > 0) wd.invoke(list);
        // The AO distance tiers: AO_LOD="camX camY camZ pixelDistance mergeDistance", else the per-pixel tier
        // everywhere (what the exactness comparisons need).
        String[] lod = System.getenv().getOrDefault("AO_LOD", "0 0 0 1000000 1000000").trim().split("\\s+");
        Method sl = VsShipOccluderList.class.getDeclaredMethod("stepLod", double.class, double.class, double.class,
            float.class, float.class, long.class);
        sl.setAccessible(true);
        sl.invoke(list, Double.parseDouble(lod[0]), Double.parseDouble(lod[1]), Double.parseDouble(lod[2]),
            Float.parseFloat(lod[3]), Float.parseFloat(lod[4]), 0L);
        int runs = rc.getInt(list);
        Field dt = VsShipOccluderList.class.getDeclaredField("directoryTexels"); dt.setAccessible(true);
        // In 32-byte units, as below: the voxels' 2n texels plus the directory and grid, rounded up.
        int entries = count > 0 ? (2 * count + dt.getInt(list) + 1) / 2 : 0;
        long ptr = ap.getLong(list);
        ByteBuffer bb = MemoryUtil.memByteBuffer(ptr, java.lang.Math.max(entries, 1) * 32);
        try (FileChannel ch = FileChannel.open(Paths.get(a[0]), StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer out = bb.duplicate(); out.limit(entries * 32); ch.write(out);
        }
        int[] slots = (int[]) rs.get(list);
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < runs; r++) sb.append(r == 0 ? "" : ",").append(slots[r]);
        System.out.println(count + " " + runs + " " + sb);
    }
}
