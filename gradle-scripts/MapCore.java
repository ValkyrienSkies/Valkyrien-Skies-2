import com.google.gson.Gson;
import net.fabricmc.tinyremapper.Main;
import org.jetbrains.java.decompiler.api.Decompiler;
import org.jetbrains.java.decompiler.main.decompiler.PrintStreamLogger;
import org.jetbrains.java.decompiler.main.decompiler.SingleFileSaver;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Run with the JDK 17 source launcher. All version-specific decisions live in the mappings. */
class MapCore {
    record Debug(String sha256, String sources, Map<String, Info> classes, Map<String, Map<Integer, String>> notes) {}
    record Info(String file, boolean split, Map<Integer, String> kotlin,
                Map<String, Map<String, String>> annotations, Map<String, Method> methods) {}
    record Method(int[] lines, Local[] locals, Map<Integer, Integer> renumber, int[][] ranges) {}
    record Local(int slot, String name, String desc, int start, int end) {}

    static LabelNode mark(MethodNode method, AbstractInsnNode[] ops, int index) {
        var label = new LabelNode();
        if (index == ops.length) method.instructions.add(label);
        else method.instructions.insertBefore(ops[index], label);
        return label;
    }

    // Labels and frames do not count as instructions. Line locations are pairs of signed deltas.
    static void debug(MethodNode method, Method data, List<Runnable> forDecompiler) {
        for (var ins : method.instructions.toArray())
            if (ins instanceof LineNumberNode) method.instructions.remove(ins);
        if (data == null) return;
        var ops = Arrays.stream(method.instructions.toArray()).filter(i -> i.getOpcode() >= 0)
                .toArray(AbstractInsnNode[]::new);
        for (int i = 0, pc = 0, line = 0; i < data.lines.length; i += 2) {
            var label = mark(method, ops, pc += data.lines[i]);
            method.instructions.insert(label, new LineNumberNode(line += data.lines[i + 1], label));
        }
        for (var v : data.locals)
            method.localVariables.add(new LocalVariableNode(v.name, v.desc, null,
                    mark(method, ops, v.start), mark(method, ops, v.end), v.slot));

        // Unmerge reused variable slots and exception ranges only in the disposable decompiler input.
        data.renumber.forEach((pc, slot) -> forDecompiler.add(() -> {
            ((VarInsnNode) ops[pc]).var = slot;
            method.maxLocals = Math.max(method.maxLocals, slot + 1);
        }));
        for (var range : data.ranges) forDecompiler.add(() -> {
            var handler = method.tryCatchBlocks.get(range[2]);
            method.tryCatchBlocks.add(new TryCatchBlockNode(mark(method, ops, range[0]),
                    mark(method, ops, range[1]), handler.handler, handler.type));
        });
    }

    @SuppressWarnings("unchecked")
    static void annotations(AnnotationNode a, Info info) {
        if (a.values == null) return;
        var keys = info.annotations.getOrDefault(a.desc, Map.of());
        for (int i = 0; i < a.values.size(); i += 2) {
            var key = (String) a.values.get(i);
            a.values.set(i, keys.getOrDefault(key, key));
            if (a.desc.equals("Lkotlin/Metadata;") && key.equals("d2"))
                info.kotlin.forEach(((List<String>) a.values.get(i + 1))::set);
        }
    }

    static byte[] bytes(ClassReader reader, ClassNode node) {
        var writer = new ClassWriter(reader, 0);
        node.accept(writer);
        return writer.toByteArray();
    }

    static void put(ZipOutputStream out, String name, byte[] data) throws IOException {
        var entry = new ZipEntry(name);
        entry.setTimeLocal(LocalDateTime.of(1980, 1, 2, 0, 0));
        out.putNextEntry(entry);
        out.write(data);
        out.closeEntry();
    }

    static void jars(Debug debug, Path work, String output) throws IOException {
        try (var in = new ZipFile(work.resolve("named.jar").toFile());
             var runtime = new ZipOutputStream(new FileOutputStream(output + ".jar"));
             var compile = new ZipOutputStream(new FileOutputStream(output + "-jvm.jar"));
             var main = new ZipOutputStream(Files.newOutputStream(work.resolve("main.jar")));
             var split = new ZipOutputStream(Files.newOutputStream(work.resolve("split.jar")))) {
            for (var entry : in.stream().sorted(Comparator.comparing(ZipEntry::getName)).toList()) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                byte[] data = in.getInputStream(entry).readAllBytes();
                if (!name.endsWith(".class")) {
                    put(runtime, name, data);
                    if (name.endsWith(".kotlin_module")) put(compile, name, data);
                    continue;
                }

                var reader = new ClassReader(data);
                var node = new ClassNode();
                reader.accept(node, 0);
                var info = Objects.requireNonNull(debug.classes.get(node.name), name);
                node.sourceFile = info.file;
                node.sourceDebug = null;
                if (node.visibleAnnotations != null) node.visibleAnnotations.forEach(a -> annotations(a, info));
                var edits = new ArrayList<Runnable>();
                for (var m : node.methods) debug(m, info.methods.get(m.name + m.desc), edits);
                byte[] binary = bytes(reader, node);
                put(runtime, name, binary);

                // Kotlin callers need JVM declarations where the optimizer left stale Kotlin signatures.
                var annotations = node.visibleAnnotations;
                if (annotations != null && name.startsWith("org/valkyrienskies/core/impl/shadow/"))
                    node.visibleAnnotations = annotations.stream().filter(a -> !a.desc.equals("Lkotlin/Metadata;")).toList();
                put(compile, name, annotations == node.visibleAnnotations ? binary : bytes(reader, node));
                node.visibleAnnotations = annotations;

                edits.forEach(Runnable::run);
                put(main, name, edits.isEmpty() ? binary : bytes(reader, node));
                if (info.split) put(split, name, binary);
            }
        }
    }

    static void sources(Debug debug, Path work, String output, String api, String internal) throws Exception {
        var files = new TreeMap<String, byte[]>();
        var log = new ByteArrayOutputStream();
        for (String part : List.of("main", "split")) {
            var dest = work.resolve(part + "-sources.jar");
            var builder = Decompiler.builder().inputs(work.resolve(part + ".jar").toFile())
                    .libraries(new File(api), new File(internal))
                    .logger(new PrintStreamLogger(new PrintStream(log)))
                    .options("thread-count", "1", "kt-enable", false, "log-level", "ERROR",
                            "dump-exception-on-error", false, "skip-extra-files", true);
            if (part.equals("split")) builder.options("decompile-inner", false, "remove-synthetic", false);
            builder.output(new SingleFileSaver(dest.toFile())).build().decompile();
            try (var jar = new ZipFile(dest.toFile())) {
                for (var entry : Collections.list(jar.entries())) {
                    var path = entry.getName();
                    if (!path.endsWith(".java")) continue;
                    String text = new String(jar.getInputStream(entry).readAllBytes(), UTF_8);
                    var lines = text.lines().toArray(String[]::new);
                    debug.notes.getOrDefault(path, Map.of()).forEach((i, note) -> lines[i - 1] += note);
                    files.put(path, (String.join("\n", lines) + "\n").getBytes(UTF_8));
                }
            }
        }
        var digest = MessageDigest.getInstance("SHA-256");
        try (var out = new ZipOutputStream(new FileOutputStream(output + "-sources.jar"))) {
            for (var file : files.entrySet()) {
                digest.update(file.getKey().getBytes(UTF_8));
                digest.update(file.getValue());
                put(out, file.getKey(), file.getValue());
            }
        }
        if (!debug.sources.equals(HexFormat.of().formatHex(digest.digest())))
            throw new IOException("Vineflower output differs from the reviewed sources. Check JDK 17 and the mapping version.\n" + log);
    }

    public static void main(String[] args) throws Exception {
        var work = Files.createDirectory(Path.of(args[2], "work"));
        String version = args[3];
        var dir = Files.createDirectories(Path.of(args[2], "org/valkyrienskies/core/impl", version));
        String output = dir.resolve("impl-" + version).toString();
        try (var zip = FileSystems.newFileSystem(Path.of(args[1]))) {
            var debug = new Gson().fromJson(Files.readString(zip.getPath("debug.json")), Debug.class);
            var sha = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(args[0])));
            if (!debug.sha256.equals(HexFormat.of().formatHex(sha)))
                throw new IOException("VSCore implementation and mappings do not match");
            var mappings = Files.copy(zip.getPath("mappings.tiny"), work.resolve("mappings.tiny"));
            Main.main(new String[]{args[0], work.resolve("named.jar").toString(), mappings.toString(),
                    "official", "named", args[4], args[5], args[6]});
            jars(debug, work, output + "-mapped");
            sources(debug, work, output, args[4], args[5]);
            for (var ext : List.of(".module", ".pom"))
                Files.copy(zip.getPath("impl" + ext), Path.of(output + ext));
        }
        try (var files = Files.list(work)) {
            for (var f : files.toList()) Files.delete(f);
        }
        Files.delete(work);
    }
}
