package org.valkyrienskies.mod.compat.iris;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.compat.sodium.impl.IrisChunkShaderBindingPoints;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Program;
import org.valkyrienskies.mod.compat.sodium.shader.VsProgramBuild;

/** What only the driver can say about a shader pack's programs. Render thread only. */
public final class IrisProgramLink {
    private IrisProgramLink() {
    }

    /**
     * Null when the program compiles and links, else the driver's log. How many varyings fit between two stages comes down to
     * how the driver packs them, so there is no counting it out of the source beforehand.
     */
    public static String failure(final Program source) {
        final Integer begun = BEGUN.remove(source);
        final int program = begun != null ? begun : build(source);
        try {
            final int[] shaders = new int[GL20.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS)];
            GL20.glGetAttachedShaders(program, null, shaders);
            for (final int shader : shaders) {
                if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) return GL20.glGetShaderInfoLog(shader).strip();
            }
            return GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE ? null
                : GL20.glGetProgramInfoLog(program).strip();
        } finally {
            GL20.glDeleteProgram(program);
        }
    }

    /** Gives up on the programs begun that nobody asked about. */
    public static void drop() {
        BEGUN.values().forEach(GL20::glDeleteProgram);
        BEGUN.clear();
    }

    /** Programs {@link #failure} will be asked about, that the driver is at work on. */
    private static final Map<Program, Integer> BEGUN = new IdentityHashMap<>();

    /**
     * Has the driver start on programs that {@link #failure} will be asked about, all at the same time if it can. What it has
     * built once it has at hand when Iris wants the same program.
     */
    public static void begin(final Collection<Program> programs) {
        if (!VsProgramBuild.inParallel()) return;
        for (final Program program : programs) BEGUN.computeIfAbsent(program, IrisProgramLink::build);
    }

    private static int build(final Program source) {
        final int program = GL20.glCreateProgram();
        // Everything as Iris does it (IrisChunkProgramOverrides.createShader), down to the order: a driver that keeps what it has
        // built only knows the same program again if it is the same in all.
        final String[] stages = {source.geometry(), source.tessControl(), source.tessEval(), source.vertex(),
            source.fragment()};
        final int[] types = {GL32.GL_GEOMETRY_SHADER, GL40.GL_TESS_CONTROL_SHADER, GL40.GL_TESS_EVALUATION_SHADER,
            GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER};
        for (int i = 0; i < stages.length; i++) {
            if (stages[i] == null) continue;
            final int shader = GL20.glCreateShader(types[i]);
            GL20.glShaderSource(shader, stages[i]);
            GL20.glCompileShader(shader);
            GL20.glAttachShader(program, shader);
            // Attached, it lives until the program goes.
            GL20.glDeleteShader(shader);
        }
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.ATTRIBUTE_POSITION_ID, "a_PosId");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.ATTRIBUTE_COLOR, "a_Color");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.ATTRIBUTE_BLOCK_TEXTURE, "a_TexCoord");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.ATTRIBUTE_LIGHT_TEXTURE, "a_LightCoord");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.BLOCK_ID, "mc_Entity");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.MID_TEX_COORD, "mc_midTexCoord");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.TANGENT, "at_tangent");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.NORMAL, "iris_Normal");
        GL20.glBindAttribLocation(program, IrisChunkShaderBindingPoints.MID_BLOCK, "at_midBlock");
        GL20.glLinkProgram(program);
        return program;
    }

    /** Runs a vertex shader by itself, with no uniforms or attributes set, and reads back its outputs: see IrisLightCoords.Runner. */
    public static float[] run(final String vertexSource, final List<String> outputs, final int floats,
        final int vertices) {
        if (floats > GL11.glGetInteger(GL30.GL_MAX_TRANSFORM_FEEDBACK_INTERLEAVED_COMPONENTS)) {
            throw new IllegalStateException("it has " + floats + " numbers of output, more than the driver can read back");
        }
        final int program = GL20.glCreateProgram();
        final int shader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        final int lastProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        final int lastArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        final int lastFeedback = GL11.glGetInteger(GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING);
        final int lastTarget = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        final boolean discarded = GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
        int array = 0, buffer = 0;
        try {
            GL20.glShaderSource(shader, vertexSource);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException(GL20.glGetShaderInfoLog(shader).strip());
            }
            GL20.glAttachShader(program, shader);
            GL30.glTransformFeedbackVaryings(program, outputs.toArray(String[]::new), GL30.GL_INTERLEAVED_ATTRIBS);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program).strip());
            }
            array = GL30.glGenVertexArrays();
            buffer = GL15.glGenBuffers();
            GL30.glBindVertexArray(array);
            GL20.glUseProgram(program);
            // This also binds it to the general target.
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, buffer);
            GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 4L * floats * vertices, GL15.GL_STREAM_READ);
            // It draws nothing, but no draw is allowed to a framebuffer that is not whole, which a pack's may not be yet.
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBeginTransformFeedback(GL11.GL_POINTS);
            GL11.glDrawArrays(GL11.GL_POINTS, 0, vertices);
            GL30.glEndTransformFeedback();
            final float[] values = new float[floats * vertices];
            final var read = MemoryUtil.memAllocFloat(values.length);
            try {
                GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0L, read);
                read.get(values);
            } finally {
                MemoryUtil.memFree(read);
            }
            return values;
        } finally {
            if (!discarded) GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, lastTarget);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
            GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, lastFeedback);
            GL20.glUseProgram(lastProgram);
            GL30.glBindVertexArray(lastArray);
            if (array != 0) GL30.glDeleteVertexArrays(array);
            if (buffer != 0) GL15.glDeleteBuffers(buffer);
            GL20.glDeleteShader(shader);
            GL20.glDeleteProgram(program);
        }
    }
}
