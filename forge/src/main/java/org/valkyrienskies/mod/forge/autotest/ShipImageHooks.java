package org.valkyrienskies.mod.forge.autotest;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.event.RegisteredListener;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.mod.api.portals.ShipPortalMouth;
import org.valkyrienskies.mod.api.portals.ShipPortalPair;
import org.valkyrienskies.mod.api.portals.ShipPortals;
import org.valkyrienskies.mod.api.render.ShipGeometryMask;
import org.valkyrienskies.mod.api.render.ShipMaterial;
import org.valkyrienskies.mod.api.render.ShipMaterialPass;
import org.valkyrienskies.mod.api.render.ShipMaterialSelection;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;

/**
 * Autotest hooks for how a ship can be drawn other than whole and plain, all through the public API: a registered
 * material, an overlay's geometry mask, and a ship split by a portal. See autotest/ship_images.txt.
 */
final class ShipImageHooks {
    private static final Logger LOGGER = LoggerFactory.getLogger("VS2-autotest");
    private static final ResourceLocation PORTAL = new ResourceLocation("valkyrienskies", "autotest");
    private static ShipMaterial checker;
    private static RegisteredListener selector, mask;

    private ShipImageHooks() {
    }

    /** Materials have to be registered before shaders load. This one is shaders/include/ship_material/autotest.glsl. */
    static void install() {
        checker = ValkyrienSkiesMod.INSTANCE.getApi().registerShipMaterial(new ResourceLocation("valkyrienskies", "autotest"));
    }

    /** ship_material off | layer &lt;tint&gt; | blended &lt;tint&gt; &lt;opacity&gt;: a checkerboard of the ship's blocks over every ship. */
    static void material(final String[] inst) {
        if (selector != null) selector.unregister();
        selector = null;
        if (inst[2].equals("off")) return;
        final var pass = switch (inst[2]) {
            case "layer" -> ShipMaterialPass.LAYER;
            case "blended" -> ShipMaterialPass.BLENDED;
            default -> throw new IllegalArgumentException("ship_material " + inst[2]);
        };
        final float tint = Float.parseFloat(inst[3]), opacity = inst.length > 4 ? Float.parseFloat(inst[4]) : 1.0F;
        selector = ValkyrienSkiesMod.INSTANCE.getApi().registerShipMaterialSelector((ship, view) ->
            new ShipMaterialSelection(checker, pass, tint, opacity, 0.0F, 0.0F));
    }

    /** ship_mask on | off | &lt;name&gt;: ask for each ship's geometry mask every frame; a name saves the next ones as pictures. */
    static void mask(final String argument) {
        if (mask != null) mask.unregister();
        mask = null;
        if (argument.equals("off")) return;
        final int[] saved = {argument.equals("on") ? Integer.MAX_VALUE : 0};
        final var seen = new java.util.HashSet<Long>();
        mask = ValkyrienSkiesMod.INSTANCE.getApi().getPostRenderShipEvent().on(event -> {
            final ShipGeometryMask result = event.geometryMask();
            if (saved[0] == Integer.MAX_VALUE || !seen.add(event.getShip().getId())) return;
            if (result == null) LOGGER.info("[autotest] ship_mask {} ship {}: none", argument, event.getShip().getId());
            else save(argument + "_" + saved[0]++, result);
        });
    }

    private static void save(final String name, final ShipGeometryMask mask) {
        final int w = mask.getTextureWidth(), h = mask.getTextureHeight();
        final int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final int alignment = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        final ByteBuffer pixels = MemoryUtil.memAlloc(w * h);
        try (NativeImage image = new NativeImage(w, h, false)) {
            RenderSystem.bindTexture(mask.getTextureId());
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, pixels);
            int full = 0, part = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    final int v = pixels.get(x + y * w) & 255;
                    if (v == 255) full++;
                    else if (v > 0) part++;
                    image.setPixelRGBA(x, h - 1 - y, 0xFF000000 | v * 0x010101);
                }
            }
            LOGGER.info("[autotest] ship_mask {}: {} full, {} partial of {}x{}", name, full, part, w, h);
            image.writeToFile(Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots/" + name + ".png"));
        } catch (final IOException e) {
            throw new IllegalStateException("ship_mask " + name, e);
        } finally {
            MemoryUtil.memFree(pixels);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, alignment);
            RenderSystem.bindTexture(previous);
        }
    }

    /** ship_portal x y z x y z halfWidth halfHeight: two upright mouths facing +z, the first where ships go in. */
    static void portal(final Minecraft minecraft, final String[] inst) {
        final double[] n = new double[8];
        for (int i = 0; i < n.length; i++) n[i] = Double.parseDouble(inst[i + 2]);
        final var server = minecraft.getSingleplayerServer();
        final var dimension = minecraft.level.dimension();
        server.execute(() -> {
            if (!ShipPortals.isSupported()) throw new IllegalStateException("ship_portal: physics backend without portals");
            final ServerLevel level = server.getLevel(dimension);
            final Vec3 right = new Vec3(1, 0, 0), up = new Vec3(0, 1, 0);
            ShipPortals.set(level, PORTAL, new ShipPortalPair(new ShipPortalMouth(new Vec3(n[0], n[1], n[2]), right, up),
                new ShipPortalMouth(new Vec3(n[3], n[4], n[5]), right, up), n[6], n[7]));
        });
    }

    /**
     * ship_stop_at z: makes the ship static once it has drifted down to that z, on the server's own time. A server that
     * falls behind can lose a drift_ship, so it is given again every two seconds until then.
     */
    static void stopAt(final Minecraft minecraft, final ServerShip ship, final double z) {
        MinecraftForge.EVENT_BUS.register(new Object() {
            private int ticks;

            @SubscribeEvent
            public void onServerTick(final TickEvent.ServerTickEvent event) {
                if (ship.getTransform().getPositionInWorld().z() > z) {
                    final double[] drift = VsAutoTestHarness.lastDrift;
                    if (++ticks % 80 == 0 && drift != null) {
                        VsAutoTestHarness.driftShip(minecraft, drift[0], drift[1], drift[2]);
                    }
                    return;
                }
                ship.setStatic(true);
                LOGGER.info("[autotest] ship_stop_at: {} stopped at {}", ship.getId(), ship.getTransform().getPositionInWorld());
                MinecraftForge.EVENT_BUS.unregister(this);
            }
        });
    }

    /** split_info: what the client has each split ship cut into. */
    static void splitInfo(final Minecraft minecraft) {
        final var ships = VSGameUtilsKt.getAllShips(minecraft.level);
        LOGGER.info("[autotest] split_info: {} split", ships.getSplitShipIds().size());
        for (final long id : ships.getSplitShipIds()) {
            for (final var piece : ships.getSplitPieces(id)) {
                LOGGER.info("[autotest] split_info {}: bounds {} planes {}", id, piece.getWorldBounds(), piece.getClippingPlanes());
            }
        }
    }
}
