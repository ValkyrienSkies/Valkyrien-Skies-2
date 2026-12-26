package org.valkyrienskies.mod.compat.sodium;

import me.jellysquid.mods.sodium.client.gl.shader.uniform.GlUniformFloat3v;
import me.jellysquid.mods.sodium.client.gl.shader.uniform.GlUniformInt;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ShaderBindingContext;

import org.valkyrienskies.mod.common.render.light.ShipShadowUniforms;
import org.valkyrienskies.mod.compat.sodium.shader.GlUniformInt3v;

/**
 * ChunkShaderInterface for the VS-modified world chunk shader. Rendered for
 * non-ship chunks when {@code dynamicShipToWorldLighting} is enabled and the
 * VsWorldFromShipLightStorage has tracked sections, so ships above the world
 * cast shadows and ship-internal emitters illuminate world blocks beneath them.
 */
public class WorldThing extends ChunkShaderInterface {
    private final GlUniformInt3v uniformRenderOrigin;
    private final GlUniformFloat3v uniformCameraFrac;
    private final GlUniformInt uniformShipEmitters;
    private final GlUniformInt uniformShipEmitterCount;
    private final GlUniformInt uniformShipOccluders;
    private final GlUniformInt uniformShipOccluderCount;
    // Compute-flooded ship light; only bound under VS_FLOOD_GRID, because sodium's bindUniform throws
    // on a name the linked program doesn't declare.
    private final GlUniformInt uniformWorldFromShipSections;
    private final GlUniformInt uniformWorldFromShipLut;
    private final GlUniformInt uniformFloodGridValid;
    private ShipShadowUniforms shadowUniforms;

    public WorldThing(ShaderBindingContext context, ChunkShaderOptions options, int features) {
        super(context, options);
        final boolean floodGrid = (features & SodiumCompat.FEATURE_FLOOD_GRID) != 0;
        this.uniformRenderOrigin = context.bindUniform("u_VsRenderOrigin", GlUniformInt3v::new);
        this.uniformCameraFrac = context.bindUniform("u_VsCameraFrac", GlUniformFloat3v::new);
        // Under VS_FLOOD_GRID the world shader takes ship light entirely from the flood, so it does
        // not declare these at all and sodium's bindUniform would throw on the missing names. They
        // remain for the non-compute fallback, which still evaluates the emitter list per fragment.
        this.uniformShipEmitters = floodGrid
            ? null : context.bindUniform("u_VsShipEmitters", GlUniformInt::new);
        this.uniformShipEmitterCount = floodGrid
            ? null : context.bindUniform("u_VsShipEmitterCount", GlUniformInt::new);
        this.uniformShipOccluders = context.bindUniform("u_VsShipOccluders", GlUniformInt::new);
        this.uniformShipOccluderCount = context.bindUniform("u_VsShipOccluderCount", GlUniformInt::new);
        this.uniformWorldFromShipSections = floodGrid
            ? context.bindUniform("u_VsWorldFromShipSections", GlUniformInt::new) : null;
        this.uniformWorldFromShipLut = floodGrid
            ? context.bindUniform("u_VsWorldFromShipLut", GlUniformInt::new) : null;
        this.uniformFloodGridValid = floodGrid
            ? context.bindUniform("u_VsFloodGridValid", GlUniformInt::new) : null;
    }

    /** {@code flooded}: false when there is only each ship's own light (VsDynamicLight.isWithoutFlood). */
    public void setFloodGridValid(final boolean valid, final boolean flooded) {
        if (this.uniformFloodGridValid != null) {
            this.uniformFloodGridValid.setInt(!valid ? 0 : flooded ? 1 : -1);
        }
    }

    public void setWorldFromShipSamplers(int sectionsUnit, int lutUnit) {
        if (this.uniformWorldFromShipSections != null) {
            this.uniformWorldFromShipSections.setInt(sectionsUnit);
        }
        if (this.uniformWorldFromShipLut != null) {
            this.uniformWorldFromShipLut.setInt(lutUnit);
        }
    }

    public ShipShadowUniforms shadowUniforms(int programId) {
        if (this.shadowUniforms == null) this.shadowUniforms = ShipShadowUniforms.lookup(programId);
        return this.shadowUniforms;
    }

    public void setRenderOrigin(int x, int y, int z) {
        this.uniformRenderOrigin.set(x, y, z);
    }

    public void setCameraFrac(float fx, float fy, float fz) {
        this.uniformCameraFrac.set(fx, fy, fz);
    }

    public void setShipEmitters(int textureUnit, int count) {
        // Null under VS_FLOOD_GRID, where the world shader does not declare the emitter uniforms at
        // all. The caller sets this unconditionally for both paths, so the check belongs here.
        if (this.uniformShipEmitters == null) {
            return;
        }
        this.uniformShipEmitters.setInt(textureUnit);
        this.uniformShipEmitterCount.setInt(count);
    }

    public void setShipOccluders(int textureUnit, int count) {
        this.uniformShipOccluders.setInt(textureUnit);
        this.uniformShipOccluderCount.setInt(count);
    }
}
