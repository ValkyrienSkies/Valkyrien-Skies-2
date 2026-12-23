package org.valkyrienskies.mod.compat.iris;

import java.nio.FloatBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;

/**
 * Feeds the uniforms and buffers that {@link IrisTerrainLightingShader} adds to a shader pack's terrain programs,
 * whenever Iris sets one of them up. Programs the patch did not reach have none of these uniforms and are left alone.
 */
public final class IrisTerrainLightingState {
    private static final FloatBuffer MATRIX = BufferUtils.createFloatBuffer(16);

    private IrisTerrainLightingState() {
    }

    public static void bind(final int program) {
        bindCuts(program);
        final int emitters = GL20.glGetUniformLocation(program, "u_VsShipEmitters");
        final int occluders = GL20.glGetUniformLocation(program, "u_VsShipOccluders");
        final int lightSections = GL20.glGetUniformLocation(program, "u_VsLightSections");
        final int lightLut = GL20.glGetUniformLocation(program, "u_VsLightLut");
        final int biomeSections = GL20.glGetUniformLocation(program, "u_VsBiomeSections");
        final int biomeLut = GL20.glGetUniformLocation(program, "u_VsBiomeLut");
        final int floodSections = GL20.glGetUniformLocation(program, "u_VsWorldFromShipSections");
        final int floodLut = GL20.glGetUniformLocation(program, "u_VsWorldFromShipLut");
        if (emitters < 0 && occluders < 0 && lightSections < 0 && lightLut < 0
            && biomeSections < 0 && biomeLut < 0 && floodSections < 0 && floodLut < 0) {
            return;
        }

        final boolean ship = SodiumCompat.isRenderingShip();
        setInt(program, "u_VsRenderingShip", ship ? 1 : 0);
        setInt(program, "u_VsSelfShipIndex", ship ? SodiumCompat.currentSelfShipIndex() : -1);

        final boolean worldLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        setInt(program, "u_VsDynamicShipLighting", worldLight ? 1 : 0);
        setInt(program, "u_VsLightSections", SodiumCompat.LIGHT_SECTIONS_TEXTURE_UNIT);
        setInt(program, "u_VsLightLut", SodiumCompat.LIGHT_LUT_TEXTURE_UNIT);
        if (worldLight && (lightSections >= 0 || lightLut >= 0)) {
            SodiumCompat.getLightStorage().bind(SodiumCompat.LIGHT_SECTIONS_TEXTURE_UNIT,
                SodiumCompat.LIGHT_LUT_TEXTURE_UNIT);
        }

        final boolean biome = VSGameConfig.CLIENT.getDynamicShipBiomeTinting();
        setInt(program, "u_VsDynamicShipBiome", biome ? 1 : 0);
        setInt(program, "u_VsBiomeSections", SodiumCompat.BIOME_SECTIONS_TEXTURE_UNIT);
        setInt(program, "u_VsBiomeLut", SodiumCompat.BIOME_LUT_TEXTURE_UNIT);
        if (biome && (biomeSections >= 0 || biomeLut >= 0)) {
            SodiumCompat.getBiomeStorage().bind(SodiumCompat.BIOME_SECTIONS_TEXTURE_UNIT,
                SodiumCompat.BIOME_LUT_TEXTURE_UNIT);
        }

        final int localToWorld = GL20.glGetUniformLocation(program, "u_VsLocalToWorld");
        if (localToWorld >= 0) {
            final var matrix = SodiumCompat.currentLocalToWorld();
            MATRIX.clear();
            if (matrix != null) matrix.get(MATRIX);
            else new org.joml.Matrix4f().get(MATRIX);
            GL20.glUniformMatrix4fv(localToWorld, false, MATRIX);
        }
        final int renderOrigin = GL20.glGetUniformLocation(program, "u_VsRenderOrigin");
        if (renderOrigin >= 0) {
            // A ship's matrix comes with its origin; for terrain it is the block the camera is in.
            final var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            final int[] ofShip = ship ? SodiumCompat.currentRenderOrigin() : null;
            final int x = ofShip != null ? ofShip[0] : Mth.floor(camera.x), y = ofShip != null ? ofShip[1] : Mth.floor(camera.y),
                z = ofShip != null ? ofShip[2] : Mth.floor(camera.z);
            GL20.glUniform3i(renderOrigin, x, y, z);
            GL20.glUniform3f(GL20.glGetUniformLocation(program, "u_VsCameraFromOrigin"), (float) (camera.x - x),
                (float) (camera.y - y), (float) (camera.z - z));
        }

        // The lists are deleted while ship-to-world lighting is off (VsDynamicLight.releaseDisabledResources), and
        // asking for one would make it again; a zero count keeps the shaders from reading the unit.
        final boolean shipLight = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        // As ShipThing and WorldThing set it for the VS chunk shaders; see include/vs_ship_shade.glsl.
        final boolean flood = VsDynamicLight.isGpuFloodActive();
        setInt(program, "u_VsFloodGridValid", !shipLight || !VsDynamicLight.isFloodGridValid() ? 0
            : VsDynamicLight.isWithoutFlood() ? -1 : ship && SodiumCompat.getShipEmitterList().size() > 0 ? 2 : 1);
        setInt(program, "u_VsWorldFromShipSections", SodiumCompat.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT);
        setInt(program, "u_VsWorldFromShipLut", SodiumCompat.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        if (shipLight && flood && (floodSections >= 0 || floodLut >= 0)) {
            SodiumCompat.getWorldFromShipStorage().bind(SodiumCompat.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT,
                SodiumCompat.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        }
        setInt(program, "u_VsDebugPaint", VSGameConfig.CLIENT.getDebugFloodPaint());

        setInt(program, "u_VsShipEmitters", SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(program, "u_VsShipEmitterCount", shipLight && emitters >= 0 ? SodiumCompat.getShipEmitterList().size() : 0);
        if (shipLight && emitters >= 0) {
            SodiumCompat.getShipEmitterList().bind(SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        }
        setInt(program, "u_VsShipOccluders", SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
        setInt(program, "u_VsShipOccluderCount",
            shipLight && occluders >= 0 ? (ship ? SodiumCompat.currentShipOccluders() : SodiumCompat.getShipOccluderList().size()) : 0);
        if (shipLight && occluders >= 0) {
            SodiumCompat.getShipOccluderList().bind(SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
        }
    }

    private static int cutsOn;
    private static boolean warnedOfCuts;

    /** Cuts the ship being drawn where its piece ends, if it is going through a portal; see IrisTerrainLightingShader.cut. */
    private static void bindCuts(final int program) {
        endCuts();
        // Where the fragments are dropped it is this, and not GL's clip distances, that says whether to.
        final int drops = GL20.glGetUniformLocation(program, "u_VsDropCount");
        final int count = drops >= 0 ? drops : GL20.glGetUniformLocation(program, "u_VsCutCount");
        if (count >= 0) GL20.glUniform1i(count, 0);
        final var piece = SodiumCompat.isRenderingShip() ? SodiumCompat.currentPiece() : null;
        if (piece == null || piece.getClippingPlanes().isEmpty()) return;
        final var matrix = SodiumCompat.currentLocalToWorld();
        final int[] origin = SodiumCompat.currentRenderOrigin();
        if (count < 0 || matrix == null || origin == null) return;
        final var planes = piece.getClippingPlanes();
        if (planes.size() > IrisTerrainLightingShader.MAX_CUTS && !warnedOfCuts) {
            warnedOfCuts = true;
            org.slf4j.LoggerFactory.getLogger("VS2").error("A ship is cut by {} portals at once; under a shader pack it is "
                + "only cut by {} of them", planes.size(), IrisTerrainLightingShader.MAX_CUTS);
        }
        final int cutCount = Math.min(planes.size(), IrisTerrainLightingShader.MAX_CUTS);
        // Only for a program that writes the clip distances: they are undefined otherwise.
        if (drops < 0) cutsOn = cutCount;
        final float[] cuts = new float[cutCount * 4];
        for (int i = 0; i < cutCount; i++) {
            final var plane = planes.get(i);
            cuts[i * 4] = (float) plane.x();
            cuts[i * 4 + 1] = (float) plane.y();
            cuts[i * 4 + 2] = (float) plane.z();
            cuts[i * 4 + 3] =
                (float) (plane.w() + plane.x() * origin[0] + plane.y() * origin[1] + plane.z() * origin[2]);
            if (drops < 0) GL11.glEnable(GL30.GL_CLIP_DISTANCE0 + i);
        }
        GL20.glUniform1i(count, cutCount);
        GL20.glUniform4fv(GL20.glGetUniformLocation(program, "u_VsCuts"), cuts);
        MATRIX.clear();
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "u_VsLocalToWorld"), false, matrix.get(MATRIX));
    }

    /** After a ship's draw: nothing else is cut. */
    public static void endCuts() {
        for (int i = 0; i < cutsOn; i++) GL11.glDisable(GL30.GL_CLIP_DISTANCE0 + i);
        cutsOn = 0;
    }

    private static void setInt(final int program, final String name, final int value) {
        final int location = GL20.glGetUniformLocation(program, name);
        if (location >= 0) GL20.glUniform1i(location, value);
    }
}
