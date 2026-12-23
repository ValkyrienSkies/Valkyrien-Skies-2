import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.valkyrienskies.mod.compat.iris.IrisLightCoords;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Program;

/** usage: PackCheck PACKGL OUT_DIR PACK_DIR...; see packs.py. */
public class PackCheck {
    private static PrintStream to;
    private static BufferedReader from;
    private static Path tmp;
    private static int files;

    public static void main(String[] args) throws Exception {
        tmp = Files.createTempDirectory("vs_packs_");
        Process gl = new ProcessBuilder(args[0]).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        to = new PrintStream(gl.getOutputStream(), true);
        from = new BufferedReader(new InputStreamReader(gl.getInputStream()));
        int bad = 0;
        for (int i = 2; i < args.length; i++) {
            Path pack = Path.of(args[i]);
            List<Path> vertex;
            try (var list = Files.list(pack)) {
                vertex = list.filter(f -> f.getFileName().toString().matches("gbuffers.*\\.vsh")).sorted().toList();
            }
            for (Path vsh : vertex) for (boolean flood : new boolean[] {true, false}) {
                String base = vsh.toString().replaceAll("\\.vsh$", "");
                Program raw = new Program(read(base + ".vsh"), read(base + ".tcs"), read(base + ".tes"), read(base + ".gsh"), read(base + ".fsh"));
                String name = pack.getFileName() + "/" + vsh.getFileName().toString().replace(".vsh", "") + (flood ? "" : " (no compute)");
                try {
                    if (flood) describe(name, IrisLightCoords.find(raw.vertex(), PackCheck::run));
                    var patched = IrisTerrainLightingShader.plan(raw, flood, false, PackCheck::run).patch(PackCheck::link);
                    String failure = link(patched.program());
                    Path out = Path.of(args[1], name.replaceAll("[^\\w./-]+", "_"));
                    Files.createDirectories(out);
                    String[] stages = {"vsh", "tcs", "tes", "gsh", "fsh"};
                    for (int s = 0; s < 5; s++) if (stages(patched.program())[s] != null) Files.writeString(out.resolve("a." + stages[s]), stages(patched.program())[s]);
                    boolean worse = failure != null || patched.note() != null;
                    if (worse) bad++;
                    System.out.println((worse ? "NOTE " : "ok   ") + name + (failure == null ? "" : "\n     DOES NOT LINK: " + cap(failure))
                        + (patched.note() == null ? "" : "\n     " + cap(patched.note())));
                } catch (RuntimeException e) {
                    bad++;
                    System.out.println("THROWS " + name + ": " + e);
                }
            }
        }
        to.close();
        System.out.println(bad == 0 ? "all fully per fragment" : bad + " with something to say");
    }

    private static String cap(String s) { return s.length() > 900 ? s.substring(0, 900) + "..." : s; }

    private static void describe(String name, IrisLightCoords.Found found) {
        for (var light : found.carriers()) {
            System.out.println("     " + name + ": light in " + light.carrier() + "\n         block " + Arrays.toString(light.block())
                + "\n         sky   " + Arrays.toString(light.sky()));
        }
    }

    private static String read(String path) throws IOException {
        return Files.exists(Path.of(path)) ? Files.readString(Path.of(path)) : null;
    }

    private static String[] stages(Program p) {
        return new String[] {p.vertex(), p.tessControl(), p.tessEval(), p.geometry(), p.fragment()};
    }

    private static Path write(String source) {
        try {
            return Files.writeString(tmp.resolve("s" + files++ + ".glsl"), source);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String answer(StringBuilder log) {
        try {
            String line = from.readLine();
            if (line == null) throw new RuntimeException("packgl died");
            if (line.startsWith("bad ")) {
                char[] text = new char[Integer.parseInt(line.substring(4)) + 1];
                for (int n = 0; n < text.length; ) n += from.read(text, n, text.length - n);
                log.append(new String(text).strip());
                return null;
            }
            return line.startsWith("ok ") ? from.readLine() : "";
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static final java.util.Map<Program, String> links = new java.util.HashMap<>();
    private static double seconds;

    /** Once for each program: the driver answers the game from its cache the second time as well. */
    private static String link(Program p) {
        if (LIGHT_ONLY) return null;
        if (links.containsKey(p)) return links.get(p);
        long start = System.nanoTime();
        links.put(p, linkNow(p));
        seconds += (System.nanoTime() - start) / 1e9;
        System.out.printf("       %.1f s to link%n", (System.nanoTime() - start) / 1e9);
        return links.get(p);
    }

    private static final boolean LIGHT_ONLY = System.getenv("PACKS_LIGHT_ONLY") != null;

    private static String linkNow(Program p) {
        StringBuilder command = new StringBuilder("link");
        for (int s = 0; s < 5; s++) if (stages(p)[s] != null) command.append(' ').append("vcegf".charAt(s)).append(' ').append(write(stages(p)[s]));
        to.println(command);
        StringBuilder log = new StringBuilder();
        return answer(log) != null ? null : log.toString();
    }

    private static float[] run(String vertex, List<String> outputs, int components, int vertices) {
        StringBuilder command = new StringBuilder("run ").append(write(vertex)).append(' ').append(vertices);
        for (String output : outputs) command.append(' ').append(output);
        to.println(command);
        StringBuilder log = new StringBuilder();
        String values = answer(log);
        if (values == null) throw new IllegalStateException(log.toString());
        String[] parts = values.trim().split(" ");
        float[] out = new float[parts.length];
        for (int i = 0; i < out.length; i++) out[i] = parts[i].contains("nan") ? Float.NaN : parts[i].contains("inf") ? Float.POSITIVE_INFINITY : Float.parseFloat(parts[i]);
        return out;
    }
}
