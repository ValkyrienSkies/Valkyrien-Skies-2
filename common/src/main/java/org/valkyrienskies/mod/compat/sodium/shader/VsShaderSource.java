package org.valkyrienskies.mod.compat.sodium.shader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads VS's chunk shader sources for Sodium's {@code ShaderParser}, which then adds the program's defines and
 * resolves {@code #import <sodium:...>}.
 *
 * <p>One source serves every Sodium generation. What differs between them in GLSL code is plain {@code #ifdef}
 * for the driver, but Sodium's parser resolves every {@code #import} it sees, inside an {@code #ifdef} or not, and
 * each generation ships different include files. So the generation's own conditionals are settled here, before the
 * parser sees the source: {@code #ifdef}/{@code #ifndef} on one of the {@link #GENERATIONS} names, with their
 * {@code #else} and {@code #endif}, keep or drop their lines by whether that name is the generation being loaded,
 * and their directives go. Every other preprocessor line is left for the driver. {@code #import
 * <valkyrienskies:...>} and {@code #import <minecraft:...>} (what VS shares with its vanilla shaders) lines that
 * survive are inlined, read through VS's own class loader (on Forge, Sodium's loader cannot see VS's resources).
 *
 * <p>Pure Java on purpose: tools/shader_check builds programs through this same class.
 */
public final class VsShaderSource {
    /** Sodium 0.5-era (Sodium 0.5 on Fabric, Embeddium on Forge) and Sodium 0.9. */
    public static final String SODIUM_05 = "VS_SODIUM_05";
    public static final String SODIUM_09 = "VS_SODIUM_09";
    /**
     * System property naming defines (space separated) to add to every VS chunk program: lets autotest scripts compare
     * variants of a shader within one launch, where frame times are comparable.
     */
    public static final String DEFINES_PROPERTY = "vs.shader.defines";
    private static final String VS = "valkyrienskies:";
    private static final Set<String> GENERATIONS = Set.of(SODIUM_05, SODIUM_09);

    private static final Pattern IFDEF = Pattern.compile("^\\s*#\\s*(ifdef|ifndef)\\s+(\\w+)\\s*(?://.*)?$");
    private static final Pattern IF_ANY = Pattern.compile("^\\s*#\\s*if(?:def|ndef)?\\b.*");
    private static final Pattern ELSE = Pattern.compile("^\\s*#\\s*else\\b.*");
    private static final Pattern ELIF = Pattern.compile("^\\s*#\\s*elif\\b.*");
    private static final Pattern ENDIF = Pattern.compile("^\\s*#\\s*endif\\b.*");
    private static final Pattern IMPORT = Pattern.compile("^\\s*#\\s*import\\s+<((?:valkyrienskies|minecraft):[^>]+)>\\s*$");

    private VsShaderSource() {
    }

    /**
     * The source at {@code assets/valkyrienskies/shaders/<path>} for {@code generation} ({@link #SODIUM_05} or
     * {@link #SODIUM_09}), its VS imports inlined.
     *
     * @throws IllegalStateException on a missing file or unbalanced generation conditionals
     */
    public static String load(final String path, final String generation) {
        return load(path, generation, Map.of());
    }

    /**
     * {@link #load(String, String)} with some imports answered by the caller: {@code includes} maps what is between an
     * {@code #import}'s angle brackets to the source to put there.
     *
     * @throws IllegalStateException also when the source imports none of a given include, whose code would be missing
     */
    public static String load(final String path, final String generation, final Map<String, String> includes) {
        if (!GENERATIONS.contains(generation)) throw new IllegalArgumentException("Unknown generation " + generation);
        final Set<String> unused = new HashSet<>(includes.keySet());
        final String source = process(read(VS + path), path, generation, includes, unused);
        if (!unused.isEmpty()) throw new IllegalStateException("VS shader " + path + " does not import " + unused);
        final String defines = System.getProperty(DEFINES_PROPERTY, "");
        if (defines.isBlank()) return source;
        final int body = source.indexOf('\n', source.indexOf("#version")) + 1;
        return source.substring(0, body) + "#define " + String.join("\n#define ", defines.trim().split("\\s+")) + "\n"
            + source.substring(body);
    }

    /**
     * The source at {@code assets/valkyrienskies/shaders/<path>}, its VS imports inlined, for code that is not
     * Sodium's: shader packs' terrain programs, through IrisTerrainLightingShader. Those are only there with Sodium 0.5.
     *
     * @throws IllegalStateException on a missing file or unbalanced generation conditionals
     */
    public static String load(final String path) {
        return process(read(VS + path), path, SODIUM_05, Map.of(), Set.of());
    }

    /**
     * A loaded program's source for drawing many ships at once (ShipIndirectDraw): the GLSL version and extension its
     * storage buffer and base instance need, and VS_SHIP_INDIRECT.
     */
    public static String indirect(final String source) {
        final int start = source.indexOf("#version"), end = source.indexOf('\n', start);
        if (start < 0) throw new IllegalArgumentException("VS shader without a #version");
        return source.substring(0, start) + "#version 430 core\n#extension GL_ARB_shader_draw_parameters : require\n"
            + "#define VS_SHIP_INDIRECT" + source.substring(end);
    }

    private static String process(final String source, final String path, final String generation,
        final Map<String, String> includes, final Set<String> unused) {
        // One entry per open conditional: whether it is a generation one (settled here), and for those whether its
        // current branch is kept. Driver conditionals pass through and only need balancing.
        final Deque<boolean[]> open = new ArrayDeque<>();
        final StringBuilder out = new StringBuilder(source.length());
        final String[] lines = source.split("\n", -1);
        for (int n = 0; n < lines.length; n++) {
            final String line = lines[n];
            final boolean live = open.stream().allMatch(frame -> !frame[0] || frame[1]);
            final Matcher ifdef = IFDEF.matcher(line);
            if (ifdef.matches() && GENERATIONS.contains(ifdef.group(2))) {
                if (generation == null) throw unbalanced(path, n, ifdef.group(2) + " outside a Sodium chunk program");
                final boolean defined = ifdef.group(2).equals(generation);
                open.push(new boolean[] {true, ifdef.group(1).equals("ifdef") == defined});
                continue;
            }
            if (IF_ANY.matcher(line).matches()) {
                open.push(new boolean[] {false, true});
            } else if (ELIF.matcher(line).matches()) {
                if (open.isEmpty()) throw unbalanced(path, n, "#elif without #if");
                if (open.peek()[0]) throw unbalanced(path, n, "#elif in a generation conditional");
            } else if (ELSE.matcher(line).matches()) {
                if (open.isEmpty()) throw unbalanced(path, n, "#else without #if");
                if (open.peek()[0]) {
                    open.peek()[1] = !open.peek()[1];
                    continue;
                }
            } else if (ENDIF.matcher(line).matches()) {
                if (open.isEmpty()) throw unbalanced(path, n, "#endif without #if");
                if (open.pop()[0]) continue;
            }
            if (!live) continue;
            final Matcher include = IMPORT.matcher(line);
            if (include.matches()) {
                final String name = include.group(1), given = includes.get(name);
                if (given != null) unused.remove(name);
                out.append(process(given != null ? given : read(name), name, generation, includes, unused));
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                continue;
            }
            out.append(line);
            if (n < lines.length - 1) out.append('\n');
        }
        if (!open.isEmpty()) throw unbalanced(path, lines.length, open.size() + " conditional(s) left open");
        return out.toString();
    }

    private static IllegalStateException unbalanced(final String path, final int line, final String what) {
        return new IllegalStateException("VS shader " + path + ":" + (line + 1) + ": " + what);
    }

    /** @param name namespace:path, as in an import */
    private static String read(final String name) {
        final String resource = "/assets/" + name.replace(":", "/shaders/");
        try (InputStream in = VsShaderSource.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("VS shader not found: " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new IllegalStateException("Failed to read VS shader " + resource, e);
        }
    }
}
