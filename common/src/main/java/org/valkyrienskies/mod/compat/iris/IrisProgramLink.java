package org.valkyrienskies.mod.compat.iris;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Program;

/**
 * Asks the driver whether a program links. How many varyings fit between two stages comes down to how the driver packs
 * them, so there is no counting it out of the source beforehand.
 */
public final class IrisProgramLink {
    private IrisProgramLink() {
    }

    /** Null when the program compiles and links, else the driver's log. Render thread only. */
    public static String failure(final Program source) {
        final int program = GL20.glCreateProgram();
        try {
            final String[] stages = {source.vertex(), source.tessControl(), source.tessEval(), source.geometry(),
                source.fragment()};
            final int[] types = {GL20.GL_VERTEX_SHADER, GL40.GL_TESS_CONTROL_SHADER, GL40.GL_TESS_EVALUATION_SHADER,
                GL32.GL_GEOMETRY_SHADER, GL20.GL_FRAGMENT_SHADER};
            for (int i = 0; i < stages.length; i++) {
                if (stages[i] == null) continue;
                final int shader = GL20.glCreateShader(types[i]);
                GL20.glShaderSource(shader, stages[i]);
                GL20.glCompileShader(shader);
                final boolean compiled = GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_TRUE;
                final String log = compiled ? null : GL20.glGetShaderInfoLog(shader);
                if (compiled) GL20.glAttachShader(program, shader);
                // Attached, it lives until the program goes.
                GL20.glDeleteShader(shader);
                if (!compiled) return log.strip();
            }
            GL20.glLinkProgram(program);
            return GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE ? null
                : GL20.glGetProgramInfoLog(program).strip();
        } finally {
            GL20.glDeleteProgram(program);
        }
    }
}
