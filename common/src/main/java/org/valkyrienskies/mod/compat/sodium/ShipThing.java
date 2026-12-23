package org.valkyrienskies.mod.compat.sodium;

import org.joml.Matrix4fc;
import org.valkyrienskies.mod.common.render.batched.ShipMaterialUniforms;

import me.jellysquid.mods.sodium.client.gl.shader.uniform.GlUniformInt;
import me.jellysquid.mods.sodium.client.gl.shader.uniform.GlUniformMatrix4f;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import org.valkyrienskies.mod.common.render.light.ShipShadowUniforms;
import org.valkyrienskies.mod.compat.sodium.shader.GlUniformInt3v;

/**
 * VS-specific chunk shader interface. Mirrors the per-feature {@code #ifdef}
 * gating in the VSH/FSH: each uniform is only bound when the shader actually
 * declares it, because sodium's {@link me.jellysquid.mods.sodium.client.gl.shader.GlProgram#bindUniform}
 * throws when a uniform name is missing from the linked program.
 *
 * <p>Feature bits are passed in from {@link SodiumCompat} at link time and
 * mirror what the shader was compiled with.
 */
public class ShipThing extends ChunkShaderInterface {
    // Ship-to-world matrix; only needed when the shader transforms the per-quad
    // face normal to world space (i.e. when shading or world-light lookup is on).
    private final GlUniformMatrix4f uniformTransformMatrix;
    // Local-to-camera-relative matrix; only needed when the VSH emits world
    // position for lighting/AO or samples world biome (uses worldPosVertex).
    private final GlUniformMatrix4f uniformLocalToCameraRel;
    // Integer camera origin; same conditions as u_LocalToCameraRel.
    private final GlUniformInt3v uniformRenderOrigin;
    // World-light buffer textures; only when VS_DYNAMIC_LIGHT.
    private final GlUniformInt uniformLightSections;
    private final GlUniformInt uniformLightLut;
    // World-biome buffer textures; only when VS_DYNAMIC_BIOME.
    private final GlUniformInt uniformBiomeSections;
    private final GlUniformInt uniformBiomeLut;
    // World-from-ship buffer textures; only when VS_SHIP_ON_SHIP. Same data
    // the world chunk shader queries so one ship can shadow / illuminate
    // another ship that happens to be nearby in world space.
    private final GlUniformInt uniformShipEmitters;
    private final GlUniformInt uniformShipEmitterCount;
    // Same per-frame solid-voxel list the world shader uses for ship-to-world
    // AO; binding it on the ship shader too lets one ship's voxels shadow
    // another ship's surface (and the same ship's own concave geometry).
    private final GlUniformInt uniformShipOccluders;
    private final GlUniformInt uniformShipOccluderCount;
    private final GlUniformInt uniformSelfShipIndex;
    private final GlUniformInt uniformShipAoFaces;
    // Compute-flooded ship light, used to gate the emitter falloff so hulls block it; only when
    // VS_FLOOD_GRID.
    private final GlUniformInt uniformWorldFromShipSections;
    private final GlUniformInt uniformWorldFromShipLut;
    private final GlUniformInt uniformFloodGridValid;
    private final boolean indirect;
    private ShipShadowUniforms shadowUniforms;

    ShipMaterialUniforms materials;

    public ShipThing(ShaderBindingContext context, ChunkShaderOptions options, int features) {
        super(context, options);
        boolean light = (features & SodiumCompat.FEATURE_LIGHT) != 0;
        boolean biome = (features & SodiumCompat.FEATURE_BIOME) != 0;
        boolean shade = (features & SodiumCompat.FEATURE_SHADE) != 0;
        boolean shipOnShip = (features & SodiumCompat.FEATURE_SHIP_ON_SHIP) != 0;
        boolean floodGrid = (features & SodiumCompat.FEATURE_FLOOD_GRID) != 0;
        boolean shipAo = shipOnShip && (features & SodiumCompat.FEATURE_NO_SHIP_AO) == 0;
        // Drawn many at once, a ship has its own values in ShipIndirectDraw's buffer.
        this.indirect = (features & SodiumCompat.FEATURE_INDIRECT) != 0;
        boolean wantTransform = !indirect && (light || shade || shipOnShip);
        boolean wantOrigin = light || biome || shipOnShip;
        boolean wantLocalToCamera = !indirect && wantOrigin;

        this.uniformTransformMatrix = wantTransform
                ? context.bindUniform("u_TransformMatrix", GlUniformMatrix4f::new) : null;
        this.uniformLocalToCameraRel = wantLocalToCamera
                ? context.bindUniform("u_LocalToCameraRel", GlUniformMatrix4f::new) : null;
        this.uniformRenderOrigin = wantOrigin
                ? context.bindUniform("u_VsRenderOrigin", GlUniformInt3v::new) : null;
        this.uniformLightSections = light
                ? context.bindUniform("u_VsLightSections", GlUniformInt::new) : null;
        this.uniformLightLut = light
                ? context.bindUniform("u_VsLightLut", GlUniformInt::new) : null;
        this.uniformBiomeSections = biome
                ? context.bindUniform("u_VsBiomeSections", GlUniformInt::new) : null;
        this.uniformBiomeLut = biome
                ? context.bindUniform("u_VsBiomeLut", GlUniformInt::new) : null;
        // Ship-on-ship light comes from the flood when the flood exists, so the shader only declares
        // the emitter list on the non-compute fallback path, and binding a name GLSL eliminated throws.
        boolean sosEmitterList = shipOnShip && !floodGrid;
        this.uniformShipEmitters = sosEmitterList
                ? context.bindUniform("u_VsShipEmitters", GlUniformInt::new) : null;
        this.uniformShipEmitterCount = sosEmitterList
                ? context.bindUniform("u_VsShipEmitterCount", GlUniformInt::new) : null;
        this.uniformShipOccluders = shipAo
                ? context.bindUniform("u_VsShipOccluders", GlUniformInt::new) : null;
        this.uniformShipOccluderCount = shipAo
                ? context.bindUniform("u_VsShipOccluderCount", GlUniformInt::new) : null;
        this.uniformShipAoFaces = shipOnShip && !indirect
            ? context.bindUniform("u_VsShipAoFaces", GlUniformInt::new) : null;
        this.uniformSelfShipIndex = shipOnShip && !indirect
            ? context.bindUniform("u_VsSelfShipIndex", GlUniformInt::new) : null;
        this.uniformWorldFromShipSections = floodGrid
                ? context.bindUniform("u_VsWorldFromShipSections", GlUniformInt::new) : null;
        this.uniformWorldFromShipLut = floodGrid
                ? context.bindUniform("u_VsWorldFromShipLut", GlUniformInt::new) : null;
        this.uniformFloodGridValid = floodGrid
            ? context.bindUniform("u_VsFloodGridValid", GlUniformInt::new) : null;
    }

    // What DefaultChunkRenderer.render sets for each ship. While ships are being collected the program is not even bound:
    // the matrices are the camera's and are set when it is (SodiumCompat.drawTogether), and the region offset goes with the
    // ship's draws.

    @Override
    public void setProjectionMatrix(final Matrix4fc matrix) {
        if (!indirect || !ShipIndirectDraw.isCollecting()) super.setProjectionMatrix(matrix);
    }

    @Override
    public void setModelViewMatrix(final Matrix4fc matrix) {
        if (!indirect || !ShipIndirectDraw.isCollecting()) super.setModelViewMatrix(matrix);
    }

    @Override
    public void setRegionOffset(final float x, final float y, final float z) {
        if (indirect) ShipIndirectDraw.regionOffset(x, y, z);
        else super.setRegionOffset(x, y, z);
    }

    /** From the camera's block to the camera, for a program that draws many ships; see u_RegionOffset in chunk/ship.vsh. */
    void setCameraOffset(final float x, final float y, final float z) {
        super.setRegionOffset(x, y, z);
    }

    public ShipShadowUniforms shadowUniforms(int programId) {
        if (this.shadowUniforms == null) this.shadowUniforms = ShipShadowUniforms.lookup(programId);
        return this.shadowUniforms;
    }

    public void setTransformMatrix(Matrix4fc matrix) {
        if (this.uniformTransformMatrix != null) this.uniformTransformMatrix.set(matrix);
    }

    public void setLocalToWorldMatrix(Matrix4fc matrix) {
        if (this.uniformLocalToCameraRel != null) this.uniformLocalToCameraRel.set(matrix);
    }

    public void setRenderOrigin(int x, int y, int z) {
        if (this.uniformRenderOrigin != null) this.uniformRenderOrigin.set(x, y, z);
    }

    public void setLightSectionsSampler(int unit) {
        if (this.uniformLightSections != null) this.uniformLightSections.setInt(unit);
    }

    public void setLightLutSampler(int unit) {
        if (this.uniformLightLut != null) this.uniformLightLut.setInt(unit);
    }

    public void setBiomeSectionsSampler(int unit) {
        if (this.uniformBiomeSections != null) this.uniformBiomeSections.setInt(unit);
    }

    public void setBiomeLutSampler(int unit) {
        if (this.uniformBiomeLut != null) this.uniformBiomeLut.setInt(unit);
    }

    public void setShipEmitters(int textureUnit, int count) {
        if (this.uniformShipEmitters != null) this.uniformShipEmitters.setInt(textureUnit);
        if (this.uniformShipEmitterCount != null) this.uniformShipEmitterCount.setInt(count);
    }

    public void setShipOccluderSampler(int textureUnit) {
        if (this.uniformShipOccluders != null) this.uniformShipOccluders.setInt(textureUnit);
    }

    public void setShipOccluderCount(int count) {
        if (this.uniformShipOccluderCount != null) this.uniformShipOccluderCount.setInt(count);
    }

    /** @param lit whether any ship gives off light; the shader skips reading ship light otherwise */
    public void setFloodGridValid(final boolean valid, final boolean lit, final boolean flooded) {
        if (this.uniformFloodGridValid != null) {
            this.uniformFloodGridValid.setInt(!valid ? 0 : !flooded ? -1 : lit ? 2 : 1);
        }
    }

    /** Index of the ship being drawn, so the ship AO can leave out its own voxels. */
    public void setShipAoFaces(final int faces) {
        if (this.uniformShipAoFaces != null) this.uniformShipAoFaces.setInt(faces);
    }

    public void setSelfShipIndex(final int index) {
        if (this.uniformSelfShipIndex != null) {
            this.uniformSelfShipIndex.setInt(index);
        }
    }

    public void setWorldFromShipSamplers(int sectionsUnit, int lutUnit) {
        if (this.uniformWorldFromShipSections != null) {
            this.uniformWorldFromShipSections.setInt(sectionsUnit);
        }
        if (this.uniformWorldFromShipLut != null) this.uniformWorldFromShipLut.setInt(lutUnit);
    }
}
