package org.valkyrienskies.mod.compat.sodium.shader;

import java.nio.ByteBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.ARBParallelShaderCompile;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.KHRParallelShaderCompile;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A chunk program the driver is building. A driver takes seconds over each of ours, and Sodium's own builder asks how
 * every step went right after it, which waits for the driver: one program after the other, each when it is first drawn
 * with. Started here and asked only in {@link #finish}, they are built at the same time, on the driver's own threads,
 * while the game goes on.
 *
 * <p>Nothing here touches Sodium, so both generations' layers build through it.
 */
public final class VsProgramBuild {
    private static final Logger LOGGER = LoggerFactory.getLogger("VS2");
    private static Boolean parallel;

    private final String name;
    private final int vertex, fragment, program;

    private VsProgramBuild(final String name, final int vertex, final int fragment, final int program) {
        this.name = name;
        this.vertex = vertex;
        this.fragment = fragment;
        this.program = program;
    }

    /**
     * Whether the driver builds programs in the background, so that starting ones that are not needed yet is free. NVIDIA's
     * has the extension but uses it only once a number of threads is asked for; all ones lets it pick.
     */
    public static boolean inParallel() {
        if (parallel == null) {
            final GLCapabilities caps = GL.getCapabilities();
            if (caps.GL_KHR_parallel_shader_compile) KHRParallelShaderCompile.glMaxShaderCompilerThreadsKHR(-1);
            else if (caps.GL_ARB_parallel_shader_compile) ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(-1);
            parallel = caps.GL_KHR_parallel_shader_compile || caps.GL_ARB_parallel_shader_compile;
            LOGGER.info("Chunk shaders are built {}", parallel ? "ahead, in parallel"
                : "one by one, when first drawn with: the driver has no parallel_shader_compile");
        }
        return parallel;
    }

    /** Starts building. The vertex inputs {@code attributes} go to {@code locations}, "fragColor" to {@code fragColor}. */
    public static VsProgramBuild start(final String name, final String vertexSource, final String fragmentSource,
        final String[] attributes, final int[] locations, final int fragColor) {
        final int vertex = compile(GL20.GL_VERTEX_SHADER, vertexSource);
        final int fragment = compile(GL20.GL_FRAGMENT_SHADER, fragmentSource);
        final int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        for (int i = 0; i < attributes.length; i++) GL20.glBindAttribLocation(program, locations[i], attributes[i]);
        GL30.glBindFragDataLocation(program, fragColor, "fragColor");
        GL20.glLinkProgram(program);
        return new VsProgramBuild(name, vertex, fragment, program);
    }

    private static int compile(final int type, final String source) {
        final int shader = GL20.glCreateShader(type);
        // No length given, as Sodium does it: some AMD drivers misread it and run past the end of the source.
        final ByteBuffer text = MemoryUtil.memUTF8(source, true);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PointerBuffer pointers = stack.pointers(text);
            GL20.nglShaderSource(shader, 1, pointers.address(), 0L);
        } finally {
            MemoryUtil.memFree(text);
        }
        GL20.glCompileShader(shader);
        return shader;
    }

    /**
     * Waits for the driver and returns the linked program, the caller's to delete.
     *
     * @throws IllegalStateException with the driver's log when it does not build
     */
    public int finish() {
        final StringBuilder errors = new StringBuilder();
        check(errors, "vertex shader", GL20.glGetShaderInfoLog(vertex),
            GL20.glGetShaderi(vertex, GL20.GL_COMPILE_STATUS));
        check(errors, "fragment shader", GL20.glGetShaderInfoLog(fragment),
            GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS));
        check(errors, "link", GL20.glGetProgramInfoLog(program), GL20.glGetProgrami(program, GL20.GL_LINK_STATUS));
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        if (errors.length() > 0) {
            GL20.glDeleteProgram(program);
            throw new IllegalStateException("VS chunk program " + name + " does not build:" + errors);
        }
        return program;
    }

    private void check(final StringBuilder errors, final String step, final String log, final int status) {
        if (status != GL11.GL_TRUE) errors.append('\n').append(step).append(": ").append(log);
        else if (!log.isBlank()) LOGGER.warn("VS chunk program {}, {}: {}", name, step, log);
    }

    /** Gives up on it. */
    public void delete() {
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        GL20.glDeleteProgram(program);
    }
}
