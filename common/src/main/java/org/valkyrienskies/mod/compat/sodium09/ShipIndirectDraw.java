package org.valkyrienskies.mod.compat.sodium09;

import java.util.ArrayList;
import java.util.List;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.gl.attribute.GlVertexFormat;
import net.caffeinemc.mods.sodium.client.gl.buffer.GlBuffer;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.DrawCommandList;
import net.caffeinemc.mods.sodium.client.gl.tessellation.GlPrimitiveType;
import net.caffeinemc.mods.sodium.client.gl.tessellation.GlTessellation;
import net.caffeinemc.mods.sodium.client.gl.tessellation.TessellationBinding;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.SharedQuadIndexBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import org.joml.Matrix4dc;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipDrawList;

/**
 * Draws many ships with one call ({@link VsShipDrawList}) on Sodium 0.9. Drawn one by one, each ship costs a rewrite of the
 * uniform block that holds the matrices, a vertex array, some eight uniforms and a draw, and Sodium's cached draws for its
 * regions have to be dropped and built again.
 *
 * <p>Sodium keeps the vertices of all regions in a few large buffers, so there is one draw for each of those that has
 * ships in it, nearly always just the one. The draws are built here from the sections' mesh data, as
 * DefaultChunkRenderer.fillCommandBuffer does, side by side rather than joined across sides, since sides another ship can
 * shade take another program.
 */
final class ShipIndirectDraw {
    /** How many draws a vertex buffer may go without ships before what is kept for it goes. */
    private static final int KEPT = 1000;

    /** The ships in one vertex buffer. */
    private static final class Group {
        final GlBuffer vertices;
        final VsShipDrawList draws = new VsShipDrawList();
        GlTessellation tessellation;
        int lastUsed;

        Group(final GlBuffer vertices) {
            this.vertices = vertices;
        }
    }

    private static final List<Group> groups = new ArrayList<>();
    /** The index buffer all draws share: quads from vertex 0 on. Ours, not Sodium's, whose ones come and go with renderers. */
    private static SharedQuadIndexBuffer indices;
    private static int time;
    private static Matrix4dc transform;
    private static int shipIndex, shipAoFaces;

    private ShipIndirectDraw() {
    }

    static void begin() {
        time++;
    }

    /** The next ship; see {@link VsShipDrawList#ship}. */
    static void ship(final Matrix4dc m, final int index, final int aoFaces) {
        transform = m;
        shipIndex = index;
        shipAoFaces = aoFaces;
        for (final Group group : groups) {
            if (group.lastUsed == time) group.draws.ship(m, index, aoFaces);
        }
    }

    private static Group group(final GlBuffer vertices) {
        Group found = null;
        for (final Group group : groups) {
            // The buffer itself, not its GL name, which a later buffer may be given.
            if (group.vertices == vertices) found = group;
        }
        if (found == null) groups.add(found = new Group(vertices));
        if (found.lastUsed != time) {
            found.lastUsed = time;
            found.draws.clear();
            found.draws.ship(transform, shipIndex, shipAoFaces);
        }
        return found;
    }

    /** Adds what this ship shows a camera at {@code camera}, in ship space, in an unsorted pass. */
    static void add(final ShipRenderLists lists, final TerrainRenderPass pass, final CameraTransform camera) {
        final boolean cullFaces = SodiumClientMod.options().performance.useBlockFaceCulling;
        final var iterator = lists.iterator(false);
        while (iterator.hasNext()) {
            final var list = iterator.next();
            final RenderRegion region = list.getRegion();
            final var storage = region.getStorage(pass);
            final var resources = region.getResources();
            final var sections = storage == null || resources == null ? null : list.sectionsWithGeometryIterator(false);
            if (sections == null) continue;
            VsShipDrawList draws = null;
            while (sections.hasNext()) {
                final int section = sections.nextByteAsInt();
                final long mesh = storage.getDataPointer(section);
                int sides = SectionRenderDataUnsafe.getSliceMask(mesh);
                if (cullFaces && sides != 0) {
                    sides &= DefaultChunkRenderer.getVisibleFaces(camera.intX, camera.intY, camera.intZ,
                        region.getChunkX() + LocalSectionIndex.unpackX(section),
                        region.getChunkY() + LocalSectionIndex.unpackY(section),
                        region.getChunkZ() + LocalSectionIndex.unpackZ(section));
                }
                if (sides == 0) continue;
                if (draws == null) {
                    draws = group(resources.getGeometryBuffer()).draws;
                    draws.region((region.getOriginX() - camera.intX) - camera.fracX,
                        (region.getOriginY() - camera.intY) - camera.fracY, (region.getOriginZ() - camera.intZ) - camera.fracZ,
                        region.getId(), Math.toIntExact(System.currentTimeMillis() - region.getCreationTime()));
                }
                // The sides are stored one after another in the order the facing list gives, a byte each.
                final long facings = SectionRenderDataUnsafe.getFacingList(mesh);
                long base = SectionRenderDataUnsafe.getBaseVertex(mesh);
                for (int i = 0; i < ModelQuadFacing.COUNT; i++) {
                    final long vertices = SectionRenderDataUnsafe.getVertexCount(mesh, i);
                    if (vertices == 0) continue;
                    final int facing = (int) (facings >>> (i * 8)) & 0xFF;
                    if ((sides >>> facing & 1) != 0) draws.draw(facing, (int) ((vertices >> 2) * 6), (int) base);
                    base += vertices;
                }
            }
        }
    }

    static boolean isEmpty(final int list) {
        for (final Group group : groups) {
            if (group.lastUsed == time && !group.draws.isEmpty(list)) return false;
        }
        return true;
    }

    /** Hands the ships and all lists to the GPU. */
    static void upload(final CommandList commandList, final GlVertexFormat format) {
        if (indices == null) indices = new SharedQuadIndexBuffer(commandList, SharedQuadIndexBuffer.IndexType.INTEGER);
        groups.removeIf(group -> {
            if (time - group.lastUsed <= KEPT) return false;
            delete(commandList, group);
            return true;
        });
        for (final Group group : groups) {
            if (group.lastUsed != time) continue;
            indices.ensureCapacity(commandList, group.draws.longestDraw());
            if (group.tessellation == null) {
                group.tessellation = commandList.createTessellation(GlPrimitiveType.TRIANGLES, new TessellationBinding[] {
                    TessellationBinding.forVertexBuffer(group.vertices, format.getShaderBindings()),
                    TessellationBinding.forElementBuffer(indices.getBufferObject())});
            }
            group.draws.upload();
        }
    }

    /** Draws one of the lists ({@link VsShipDrawList}); the program that goes with it is bound. */
    static void draw(final CommandList commandList, final int list) {
        for (final Group group : groups) {
            if (group.lastUsed != time || group.draws.isEmpty(list)) continue;
            try (DrawCommandList draw = commandList.beginTessellating(group.tessellation)) {
                group.draws.draw(list);
            }
        }
    }

    /** With the renderer, whose vertex buffers go and whose vertex format may be another next time. */
    static void delete(final CommandList commandList) {
        for (final Group group : groups) delete(commandList, group);
        groups.clear();
        if (indices != null) indices.delete(commandList);
        indices = null;
    }

    private static void delete(final CommandList commandList, final Group group) {
        if (group.tessellation != null) group.tessellation.delete(commandList);
        group.draws.delete();
    }
}
