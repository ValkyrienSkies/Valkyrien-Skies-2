import java.nio.file.Files;
import java.nio.file.Path;
import org.valkyrienskies.mod.compat.sodium.shader.VsShaderSource;

/** usage: VsShaderDump OUT_DIR GENERATION PATH...  writes VsShaderSource.load(PATH, GENERATION) to OUT_DIR/PATH. */
public class VsShaderDump {
    public static void main(String[] args) throws Exception {
        for (int i = 2; i < args.length; i++) {
            Path out = Path.of(args[0], args[1], args[i]);
            Files.createDirectories(out.getParent());
            Files.writeString(out, VsShaderSource.load(args[i], args[1]));
            if (!args[i].endsWith("ship.fsh")) continue;
            // With a material registered, as ShipMaterials.materialSource writes the include.
            String name = "include/vs_ship_materials.glsl";
            String base;
            try (var in = VsShaderDump.class.getResourceAsStream("/assets/minecraft/shaders/" + name)) {
                base = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            String materials = "#define VS_SHIP_MATERIALS\n"
                + "void vs_applyRegisteredMaterial(int id, vec3 shipPos, vec4 params, inout vec4 color) {\n"
                + "if (id == 1) {\ncolor = mix(color, vec4(fract(shipPos), 1.0), params.x);\n}\n}\n" + base;
            Files.writeString(Path.of(out + ".materials"), VsShaderSource.load(args[i], args[1],
                java.util.Map.of("minecraft:" + name, materials)));
        }
    }
}
