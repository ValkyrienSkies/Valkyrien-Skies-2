package org.valkyrienskies.mod.forge.autotest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Matrix4f;
import org.valkyrienskies.core.api.ships.ClientShip;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.util.datastructures.DenseBlockPosSet;
import org.valkyrienskies.mod.common.assembly.ShipAssemblyKt;
import org.valkyrienskies.mod.compat.sodium.shader.VsWorldFromShipLightStorage;

/**
 * Script-driven in-game test harness with screenshot capture, for driving the dev client without a human (or a
 * pile of xdotool). Inert unless the JVM property {@code vs.autotest} names a script file, wired through the
 * {@code vs_autotest} Gradle property — see {@code forge/build.gradle} and {@code autotest/run.sh}.
 *
 * <p>Ported from the Simulated-Project harness of the same design, trimmed to what VS itself needs and with
 * lighting-specific hooks added. The point of running here rather than there is Sodium: the ship-to-world light
 * path only exists behind Sodium's chunk-shader swap, and that project has no Sodium at runtime.
 *
 * <p>The script is line-based; {@code #} starts a comment. One instruction runs per client tick (except waits):
 * <pre>
 *   load-world &lt;dir&gt;      open an existing save by directory name
 *   world &lt;name&gt;         create a fresh superflat creative world
 *   wait-level             block until the player exists and no screen is open
 *   wait &lt;ticks&gt;         idle N client ticks
 *   wait-ships &lt;n&gt;      hold until the client has n ships loaded — use after any command that spawns
 *                         ships, since `cmd` returns before the server has assembled them
 *   cmd &lt;command&gt;        run a command as the player (no leading slash)
 *   look &lt;yaw&gt; &lt;pitch&gt; set the client player's rotation
 *   hud on|off            show/hide the HUD — off makes every pixel of a screenshot world content,
 *                         which matters when a shot is going to be measured rather than eyeballed
 *   run &lt;hook args...&gt;   invoke a named Java hook (below)
 *   screenshot &lt;name&gt;    capture the framebuffer to screenshots/&lt;name&gt;.png
 *   portrait &lt;name&gt; [ship=&lt;id|name&gt;] [fullbright] [opaque] [be] [stage=world]
 *                         draw a ship portrait off-screen from a shipyard camera framed on the ship, save
 *                         it to screenshots/&lt;name&gt;.png and log its coverage (autotest/perf/portrait_check.py)
 *   log &lt;message&gt;        marker line into the log
 *   quit                   stop the client
 * </pre>
 *
 * <p>Hooks:
 * <pre>
 *   light_ship &lt;x&gt; &lt;y&gt; &lt;z&gt; &lt;emitter&gt;   a 3x3x3 hull with an emitter block sealed at its centre,
 *                                                assembled into a ship and parked (static) at that world position
 *   hull open|closed                            remove / restore the centre block of that ship's hull floor
 *   ship_light_info                             log the ship's shipyard origin and world transform
 *   rotate_ship &lt;yaw&gt; &lt;pitch&gt; &lt;roll&gt;   turn the ship in place, in degrees
 *   move_ship &lt;dx&gt; &lt;dy&gt; &lt;dz&gt;          park the ship at spawn+delta, keeping its rotation;
 *                                                fractional deltas take it off the world block lattice
 * </pre>
 */
public final class VsAutoTestHarness {
    private static final Logger LOGGER = LoggerFactory.getLogger("VS2-autotest");
    private static final int WAIT_LEVEL_TIMEOUT_TICKS = 20 * 60 * 5;
    /** Ships have to be assembled on the server, synced, and have their chunks built before they render. */
    private static final int WAIT_SHIPS_TIMEOUT_TICKS = 20 * 60;
    private static final long EXIT_GRACE_MILLIS = 10_000L;

    private List<String[]> instructions;
    private Path scriptPath;
    private int pc;
    private int waitTicks;
    private int waitServerTick;
    private org.joml.Vector3d walkStep;
    private int burstRemaining;
    private int burstIndex;
    private String burstPrefix = "burst";
    private boolean waitingForLevel;
    private int waitedForLevel;
    /** Non-zero while a {@code wait-ships} instruction is holding; see {@link #step}. */
    private int waitShips;
    private int waitedShips;
    private boolean started;
    private boolean done;

    /** Shipyard position of the emitter at the centre of the light-test ship, for the {@code hull} hook. */
    private static BlockPos lightShipCentre;
    /** Shipyard floor block under each light ship's emitter, for voxel_info. */
    private static final List<BlockPos> lightShipFloors = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static ServerShip lightShip;
    private static Block lightShipEmitter;
    /** Where light_ship parked the ship, so move_ship can offset from it instead of accumulating. */
    private static org.joml.Vector3dc lightShipSpawnPos;
    /** Per-tick drag delta, applied every tick while non-null; see {@link #dragShip}. */
    private static org.joml.Vector3dc dragDelta;
    /** With it, how much the ship turns every tick; {@code drag_ship dx dy dz yaw pitch roll}. */
    private static org.joml.Quaterniondc dragSpin;

    public static void install() {
        final String script = System.getProperty("vs.autotest");
        if (script == null || script.isBlank()) {
            return;
        }
        final VsAutoTestHarness harness = new VsAutoTestHarness();
        harness.scriptPath = Path.of(script);
        try {
            final List<String[]> parsed = new ArrayList<>();
            for (String line : Files.readAllLines(harness.scriptPath)) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                parsed.add(line.split("\\s+"));
            }
            harness.instructions = parsed;
            // Only for scripts that use it: a registered material is compiled into every ship shader.
            if (parsed.stream().anyMatch(inst -> inst.length > 1 && inst[1].equals("ship_material"))) ShipImageHooks.install();
        } catch (final IOException e) {
            throw new IllegalStateException("autotest script unreadable: " + script, e);
        }
        MinecraftForge.EVENT_BUS.addListener(harness::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(Stalls::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(Stalls::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(TickCost::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(TickCost::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(harness::onRenderLevelStage);
        MinecraftForge.EVENT_BUS.addListener(FrameTimer::onRenderTick);
        MinecraftForge.EVENT_BUS.addListener(Film::onCamera);
        MinecraftForge.EVENT_BUS.addListener(Film::onRenderTick);
        // Portrait passes log their GL state (SodiumCompat#portraitDebug) only under the harness.
        System.setProperty("vs.portrait.debug", "true");
        LOGGER.info("[autotest] installed with {} instructions from {}", harness.instructions.size(), script);
    }

    /** A {@code portrait} instruction waiting for the next frame's level render; null when none. */
    private String[] pendingPortrait;
    private int portraitWaited;
    private com.mojang.blaze3d.pipeline.TextureTarget portraitTarget;
    private static final int PORTRAIT_SIZE = 256;

    /**
     * Draws a pending portrait into a render target of its own, once the level has finished rendering.
     *
     * <p>Off-screen on purpose. A portrait is meant for the caller's framebuffer, and drawn into the world's
     * one it would be measured against the world behind it: mobs, sky and the world's own copy of the ship
     * all land in any difference, and a portrait drawn somewhere off-screen reads exactly like one that drew
     * nothing. In a cleared target of its own, every pixel that is not the clear colour is the portrait.
     */
    private void onRenderLevelStage(final net.minecraftforge.client.event.RenderLevelStageEvent event) {
        if (this.pendingPortrait == null || this.done) {
            return;
        }
        // `stage=world` draws in the middle of the level render, after translucent terrain, where a shader pack
        // is still rendering the world with its G-buffers bound; by default it waits for the level to finish.
        final boolean midLevel = java.util.Arrays.stream(this.pendingPortrait).anyMatch("stage=world"::equalsIgnoreCase);
        final var wanted = midLevel
            ? net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS
            : net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_LEVEL;
        if (event.getStage() != wanted) {
            return;
        }
        final String[] inst = this.pendingPortrait;
        this.pendingPortrait = null;
        try {
            drawPortrait(Minecraft.getInstance(), inst);
        } catch (final Throwable t) {
            LOGGER.error("[autotest] portrait {} FAILED", inst.length > 1 ? inst[1] : "?", t);
            this.finish(Minecraft.getInstance(), "FAIL portrait: " + t);
        }
    }

    /**
     * {@code portrait <name> [ship=<id>] [fullbright] [opaque] [be]}: draw the ship (by default the one
     * nearest the player) from a camera in its own shipyard coordinates, framed on its shipyard bounds,
     * save it as screenshots/&lt;name&gt;.png and log what the image holds.
     */
    private void drawPortrait(final Minecraft minecraft, final String[] inst) {
        final String name = inst[1];
        long shipId = -1;
        boolean fullBright = false;
        boolean opaqueOnly = false;
        boolean blockEntities = false;
        for (int i = 2; i < inst.length; i++) {
            final String arg = inst[i].toLowerCase(Locale.ROOT);
            if (arg.startsWith("ship=")) {
                final String ref = inst[i].substring(5);
                final Long named = namedShips.get(ref);
                shipId = named != null ? named : Long.parseLong(ref);
            }
            else if (arg.equals("fullbright")) fullBright = true;
            else if (arg.equals("opaque")) opaqueOnly = true;
            else if (arg.equals("be")) blockEntities = true;
            else if (arg.equals("stage=world")) continue;
            else throw new IllegalArgumentException("portrait: unknown argument " + inst[i]);
        }
        final ClientLevel level = minecraft.level;
        ClientShip ship = null;
        double best = Double.MAX_VALUE;
        for (final ClientShip candidate : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (shipId >= 0) {
                if (candidate.getId() == shipId) ship = candidate;
                continue;
            }
            final double d = candidate.getRenderTransform().getPosition()
                .distanceSquared(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ());
            if (d < best) {
                best = d;
                ship = candidate;
            }
        }
        if (ship == null) throw new IllegalStateException("portrait: no ship to draw (ship=" + shipId + ")");
        final org.joml.primitives.AABBic bounds = ship.getShipAABB();
        if (bounds == null) throw new IllegalStateException("portrait: ship " + ship.getId() + " has no shipyard bounds");

        // Camera in shipyard coordinates, on a fixed diagonal, far enough back that the bounds' bounding sphere
        // fits the view: the frame then depends only on the ship's shipyard contents, never on where the world
        // has put the ship.
        final double cx = (bounds.minX() + bounds.maxX()) * 0.5;
        final double cy = (bounds.minY() + bounds.maxY()) * 0.5;
        final double cz = (bounds.minZ() + bounds.maxZ()) * 0.5;
        final double ex = bounds.maxX() - bounds.minX();
        final double ey = bounds.maxY() - bounds.minY();
        final double ez = bounds.maxZ() - bounds.minZ();
        final double radius = 0.5 * Math.sqrt(ex * ex + ey * ey + ez * ez);
        final float fov = (float) Math.toRadians(40.0);
        final double distance = radius / Math.sin(fov * 0.5) * 1.15;
        final org.joml.Vector3d dir = new org.joml.Vector3d(0.55, 0.45, -0.7).normalize();
        final double eyeX = cx + dir.x * distance;
        final double eyeY = cy + dir.y * distance;
        final double eyeZ = cz + dir.z * distance;
        final Matrix4f modelView = new Matrix4f().setLookAt(0f, 0f, 0f,
            (float) -dir.x, (float) -dir.y, (float) -dir.z, 0f, 1f, 0f);
        final Matrix4f projection = new Matrix4f().setPerspective(fov, 1f, 0.05f, (float) (distance + radius * 2 + 8));

        if (this.portraitTarget == null) {
            this.portraitTarget = new com.mojang.blaze3d.pipeline.TextureTarget(PORTRAIT_SIZE, PORTRAIT_SIZE, true, Minecraft.ON_OSX);
        }
        this.portraitTarget.setClearColor(0f, 0f, 0f, 0f);
        this.portraitTarget.clear(Minecraft.ON_OSX);
        this.portraitTarget.bindWrite(true);
        final boolean drew;
        try {
            drew = org.valkyrienskies.mod.api.render.ShipPortraits.render(level, ship, modelView, projection,
                eyeX, eyeY, eyeZ, opaqueOnly, fullBright, blockEntities);
        } finally {
            minecraft.getMainRenderTarget().bindWrite(true);
        }

        final com.mojang.blaze3d.platform.NativeImage image =
            new com.mojang.blaze3d.platform.NativeImage(PORTRAIT_SIZE, PORTRAIT_SIZE, false);
        try {
            com.mojang.blaze3d.systems.RenderSystem.bindTexture(this.portraitTarget.getColorTextureId());
            image.downloadTexture(0, false);
            image.flipY();
            int covered = 0;
            int x0 = PORTRAIT_SIZE, y0 = PORTRAIT_SIZE, x1 = -1, y1 = -1;
            double luminance = 0.0;
            for (int y = 0; y < PORTRAIT_SIZE; y++) {
                for (int x = 0; x < PORTRAIT_SIZE; x++) {
                    final int abgr = image.getPixelRGBA(x, y);
                    if (abgr == 0) continue;
                    covered++;
                    x0 = Math.min(x0, x);
                    y0 = Math.min(y0, y);
                    x1 = Math.max(x1, x);
                    y1 = Math.max(y1, y);
                    luminance += 0.2126 * (abgr & 0xFF) + 0.7152 * ((abgr >> 8) & 0xFF) + 0.0722 * ((abgr >> 16) & 0xFF);
                }
            }
            final Path out = minecraft.gameDirectory.toPath().resolve("screenshots").resolve(name + ".png");
            Files.createDirectories(out.getParent());
            image.writeToFile(out);
            // The world rotation is logged so the checker can tell a portrait taken after a turn from one
            // taken after a turn that never applied: a silhouette compared across a no-op rotation passes
            // trivially, and rotate_ship has failed silently before.
            final org.joml.Quaterniondc rotation = ship.getRenderTransform().getShipToWorldRotation();
            LOGGER.info("[autotest] portrait {}: ship {} drew={} covered={} of {} bbox={},{}-{},{} luminance={} "
                    + "rotation={},{},{},{} fullbright={} opaque={} be={} shipyardCamera=({}, {}, {}) worldPos={}",
                name, ship.getId(), drew, covered, PORTRAIT_SIZE * PORTRAIT_SIZE, x0, y0, x1, y1,
                covered == 0 ? 0.0 : luminance / covered, rotation.x(), rotation.y(), rotation.z(), rotation.w(),
                fullBright, opaqueOnly, blockEntities, eyeX, eyeY, eyeZ, ship.getRenderTransform().getPosition());
        } catch (final IOException e) {
            throw new IllegalStateException("portrait: could not write " + name, e);
        } finally {
            image.close();
        }
    }

    /** How many ships the client has loaded; zero until the level exists, so {@code wait-ships} can poll it. */
    private static int loadedShipCount(final Minecraft minecraft) {
        if (minecraft.level == null) {
            return 0;
        }
        return org.valkyrienskies.mod.common.VSGameUtilsKt
            .getShipObjectWorld(minecraft.level).getLoadedShips().size();
    }

    /** GL errors the driver reported during the run; logged at the end as {@code [autotest] gl errors: N}. */
    private static int glErrors;
    /** Held so the callback is not collected while GL still calls it. */
    private static org.lwjgl.opengl.GLDebugMessageCallback glErrorCallback;

    /**
     * Logs every GL error the driver reports, synchronously so the stack trace points at the call that made it.
     * Minecraft's own debug log is off in a normal run, and an error that leaves nothing on screen (a uniform set
     * with no program bound) otherwise passes every image check unseen.
     */
    private static void installGlErrorLog() {
        if (!org.lwjgl.opengl.GL.getCapabilities().GL_KHR_debug) {
            LOGGER.warn("[autotest] GL_KHR_debug missing; GL errors are not counted");
            glErrors = -1;
            return;
        }
        glErrorCallback = org.lwjgl.opengl.GLDebugMessageCallback.create((source, type, id, severity, length, message, user) -> {
            if (type != org.lwjgl.opengl.KHRDebug.GL_DEBUG_TYPE_ERROR) return;
            glErrors++;
            if (glErrors <= 20) {
                LOGGER.error("[autotest] GL error 0x{}: {}", Integer.toHexString(id),
                    org.lwjgl.opengl.GLDebugMessageCallback.getMessage(length, message), new Throwable("GL error"));
            }
        });
        org.lwjgl.opengl.GL11C.glEnable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT);
        org.lwjgl.opengl.GL11C.glEnable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS);
        org.lwjgl.opengl.KHRDebug.glDebugMessageCallback(glErrorCallback, 0L);
        // Self-test: an invalid enum must reach the callback, or a clean count would mean nothing.
        org.lwjgl.opengl.GL11C.glEnable(0x7FFF);
        org.lwjgl.opengl.GL11C.glGetError();
        if (glErrors != 1) {
            throw new IllegalStateException("GL error callback did not see a deliberate GL_INVALID_ENUM (saw " + glErrors + ")");
        }
        glErrors = 0;
        LOGGER.info("[autotest] GL error log installed (self-test passed)");
    }

    private void onClientTick(final TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || this.done) {
            return;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        // Hold until the game is interactive (loading overlay gone) so `world` fires from the title screen.
        if (!this.started) {
            if (minecraft.getOverlay() != null) {
                return;
            }
            this.started = true;
            installGlErrorLog();
            LOGGER.info("[autotest] starting script");
        }
        if (steadyLight) holdLight(minecraft);
        try {
            this.step(minecraft);
        } catch (final Throwable t) {
            LOGGER.error("[autotest] FAILED at instruction {} of {}", this.pc, this.instructions.size(), t);
            this.finish(minecraft, "FAIL instruction " + this.pc + ": " + t);
        }
    }

    private void step(final Minecraft minecraft) {
        applyDrag(minecraft);
        // A burst grabs one frame per tick with nothing else running in between, so the frames form a
        // real time series. Flicker is a frame-to-frame property and cannot be seen in settled shots
        // taken seconds apart -- the first attempt at a motion test did exactly that and found nothing.
        // Moves the player every tick, bursts included, so camera motion can be captured frame by frame.
        if (this.walkStep != null && minecraft.player != null) {
            minecraft.player.setPos(minecraft.player.getX() + this.walkStep.x, minecraft.player.getY() + this.walkStep.y,
                minecraft.player.getZ() + this.walkStep.z);
        }
        // Nothing else happens while a film runs.
        if (Film.running()) return;
        if (this.burstRemaining > 0) {
            this.burstRemaining--;
            screenshot(minecraft, String.format("%s_%03d", this.burstPrefix, this.burstIndex++));
            return;
        }
        if (this.waitTicks > 0) {
            this.waitTicks--;
            return;
        }
        if (minecraft.getSingleplayerServer() != null
            && minecraft.getSingleplayerServer().getTickCount() < this.waitServerTick) {
            return;
        }
        if (FrameTimer.running() || TickCost.running()) {
            return;
        }
        // A portrait is drawn in the next frame's level render; hold the script until it has been.
        if (this.pendingPortrait != null) {
            if (++this.portraitWaited > 200) {
                throw new IllegalStateException("portrait: no level render in 200 ticks to draw it in");
            }
            return;
        }
        // `cmd` fires and returns immediately, so a ship-spawning command is still running long after it:
        // the 60-ship jenga took 4.7 s on the server thread. A fixed `wait` after one races it, and every
        // instruction downstream then lands before a single ship exists and quietly does nothing.
        if (this.waitShips > 0) {
            final int loaded = loadedShipCount(minecraft);
            if (loaded >= this.waitShips) {
                LOGGER.info("[autotest] {} ships loaded after {} ticks", loaded, this.waitedShips);
                this.waitShips = 0;
            } else if (++this.waitedShips > WAIT_SHIPS_TIMEOUT_TICKS) {
                throw new IllegalStateException("wait-ships: only " + loaded + " of " + this.waitShips
                    + " ships loaded after " + WAIT_SHIPS_TIMEOUT_TICKS + " ticks");
            } else {
                return;
            }
        }
        if (this.waitingForLevel) {
            // A save made with mods this dev instance does not have stops on the datapack-failure
            // prompt. Its first button is "proceed anyway", which is what a human would click; without
            // this the harness just times out staring at the screen.
            if (minecraft.screen instanceof net.minecraft.client.gui.screens.DatapackLoadFailureScreen) {
                for (final net.minecraft.client.gui.components.events.GuiEventListener child
                    : minecraft.screen.children()) {
                    if (child instanceof net.minecraft.client.gui.components.Button button) {
                        LOGGER.info("[autotest] datapack failure screen: pressing '{}'",
                            button.getMessage().getString());
                        button.onPress();
                        break;
                    }
                }
                return;
            }
            if (minecraft.player != null && minecraft.level != null && minecraft.screen == null) {
                this.waitingForLevel = false;
                LOGGER.info("[autotest] level ready after {} ticks", this.waitedForLevel);
            } else if (++this.waitedForLevel > WAIT_LEVEL_TIMEOUT_TICKS) {
                throw new IllegalStateException("world never became ready (screen=" + minecraft.screen + ")");
            } else {
                return;
            }
        }
        if (this.pc >= this.instructions.size()) {
            this.finish(minecraft, "OK");
            return;
        }

        final String[] inst = this.instructions.get(this.pc++);
        LOGGER.info("[autotest] [{}] {}", this.pc - 1, String.join(" ", inst));
        switch (inst[0].toLowerCase(Locale.ROOT)) {
            case "world" -> this.createWorld(minecraft, inst[1]);
            case "load-world" -> this.loadWorld(minecraft, join(inst, 1));
            case "wait-level" -> {
                this.waitingForLevel = true;
                this.waitedForLevel = 0;
            }
            case "wait" -> this.waitTicks = Integer.parseInt(inst[1]);
            // wait-server <ticks>: until the server has done that many more, however long it is held up
            case "wait-server" ->
                this.waitServerTick = minecraft.getSingleplayerServer().getTickCount() + Integer.parseInt(inst[1]);
            case "wait-ships" -> {
                this.waitShips = Integer.parseInt(inst[1]);
                this.waitedShips = 0;
            }
            case "burst" -> {
                this.burstRemaining = Integer.parseInt(inst[1]);
                this.burstPrefix = inst.length > 2 ? inst[2] : "burst";
                this.burstIndex = 0;
            }
            case "cmd" -> minecraft.player.connection.sendCommand(join(inst, 1));
            case "walk" -> this.walkStep = new org.joml.Vector3d(Double.parseDouble(inst[1]),
                Double.parseDouble(inst[2]), Double.parseDouble(inst[3]));
            case "walk_stop" -> this.walkStep = null;
            case "shaders" -> {
                // `shaders pack <file name>`: load that pack; names may hold spaces.
                if ("pack".equalsIgnoreCase(inst[1])) {
                    try {
                        final var config = net.irisshaders.iris.Iris.getIrisConfig();
                        config.setShaderPackName(join(inst, 2));
                        config.setShadersEnabled(true);
                        config.save();
                        net.irisshaders.iris.Iris.reload();
                    } catch (final IOException e) {
                        throw new IllegalStateException("shaders: could not load " + join(inst, 2), e);
                    }
                    LOGGER.info("[autotest] shaders pack={} active={}", net.irisshaders.iris.Iris.getCurrentPackName(),
                        org.valkyrienskies.mod.compat.iris.IrisCompat.isIrisShaderActive());
                    return;
                }
                try {
                    net.irisshaders.iris.api.v0.IrisApi.getInstance().getConfig()
                        .setShadersEnabledAndApply("on".equalsIgnoreCase(inst[1]));
                } catch (final Exception e) {
                    throw new IllegalStateException("shaders: could not switch", e);
                }
            }
            // `keep_shaders <name>`: the pack's terrain programs as Iris hands them over, before VS patches them (it writes them out
            // in a dev run), into pack_shaders/<name>/ for tools/shader_check/packs.py.
            case "keep_shaders" -> {
                final var to = minecraft.gameDirectory.toPath().resolve("pack_shaders").resolve(inst[1]);
                try (var files = java.nio.file.Files.list(minecraft.gameDirectory.toPath().resolve("patched_shaders"))) {
                    java.nio.file.Files.createDirectories(to);
                    for (final var file : files.filter(f -> f.getFileName().toString().contains("_sodium")).toList()) {
                        java.nio.file.Files.copy(file, to.resolve(file.getFileName().toString().substring(4)),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (final IOException e) {
                    throw new IllegalStateException("keep_shaders", e);
                }
            }
            case "look" -> {
                minecraft.player.setYRot(Float.parseFloat(inst[1]));
                minecraft.player.setXRot(Float.parseFloat(inst[2]));
            }
            case "run" -> runHook(minecraft, inst);
            // Vertical degrees; the user's own comes back with options.txt after the run.
            case "fov" -> minecraft.options.fov().set(Integer.parseInt(inst[1]));
            case "hud" -> minecraft.options.hideGui = !"on".equalsIgnoreCase(inst[1]);
            case "screenshot" -> screenshot(minecraft, inst[1]);
            case "portrait" -> {
                this.pendingPortrait = inst;
                this.portraitWaited = 0;
            }
            case "log" -> LOGGER.info("[autotest] MARK: {}", join(inst, 1));
            case "quit" -> this.finish(minecraft, "OK");
            default -> throw new IllegalArgumentException("unknown instruction: " + inst[0]);
        }
    }

    private static void runHook(final Minecraft minecraft, final String[] inst) {
        switch (inst[1].toLowerCase(Locale.ROOT)) {
            case "light_ship" -> spawnLightShip(minecraft,
                Integer.parseInt(inst[2]), Integer.parseInt(inst[3]), Integer.parseInt(inst[4]),
                blockByName(inst[5]));
            case "biome_ship" -> spawnBiomeShip(minecraft,
                Integer.parseInt(inst[2]), Integer.parseInt(inst[3]), Integer.parseInt(inst[4]));
            case "hull" -> setHull(minecraft, "open".equalsIgnoreCase(inst[2]));
            case "ship_light_info" -> logShipLightInfo(minecraft);
            case "rotate_ship" -> rotateShip(minecraft,
                Double.parseDouble(inst[2]), Double.parseDouble(inst[3]), Double.parseDouble(inst[4]));
            case "block_ship" -> spawnBlockShip(minecraft, inst[2], Integer.parseInt(inst[3]), Integer.parseInt(inst[4]),
                Integer.parseInt(inst[5]), blockByName(inst[6]), inst.length > 7 ? Integer.parseInt(inst[7]) : 3);
            case "portrait_ship" -> spawnPortraitShip(minecraft, inst[2],
                Integer.parseInt(inst[3]), Integer.parseInt(inst[4]), Integer.parseInt(inst[5]));
            case "light_probe" -> lightProbe(minecraft);
            case "voxel_info" -> {
                for (final BlockPos floor : lightShipFloors) {
                    LOGGER.info("[autotest] voxel_info floor {} client={} server={}", floor,
                        minecraft.level.getBlockState(floor).getBlock(),
                        minecraft.getSingleplayerServer().getLevel(minecraft.level.dimension()).getBlockState(floor).getBlock());
                }
                for (final ClientShip ship : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(minecraft.level)
                    .getLoadedShips()) {
                    LOGGER.info("[autotest] voxel_info ship {}: {}", ship.getId(),
                        org.valkyrienskies.mod.common.render.light.VsDynamicLight.getShipVoxelCache().describe(ship.getId()));
                }
            }
            case "flood_dump" -> floodDump(minecraft, Integer.parseInt(inst[2]), inst.length > 3 ? inst[3] : "light");
            case "dump_programs" -> dumpPrograms(minecraft);
            // run ship_budget <flood sections> <light cells> <ao texels>: what is there for ships; see VsShipBudget.
            case "ship_budget" -> org.valkyrienskies.mod.compat.sodium.shader.VsShipBudget.set(Long.parseLong(inst[2]),
                Long.parseLong(inst[3]), Long.parseLong(inst[4]));
            // run window <width> <height>: the size of the game's window; AUTOTEST_W and _H are the display's.
            case "window" -> org.lwjgl.glfw.GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(),
                Integer.parseInt(inst[2]), Integer.parseInt(inst[3]));
            // run flood_sweeps <sections a frame> [ms]: how much of the light flood is done in a frame, and how long after one
            // began the next does; 2048 and 33 are normal.
            case "flood_sweeps" -> {
                org.valkyrienskies.mod.compat.sodium.shader.VsShipBudget.sweeps = Long.parseLong(inst[2]);
                if (inst.length > 3) org.valkyrienskies.mod.compat.sodium.shader.VsShipBudget.floodEveryNanos = Long.parseLong(inst[3]) * 1_000_000L;
            }
            case "occluders" -> LOGGER.info("[autotest] occluders {}:{}",
                org.valkyrienskies.mod.common.render.light.VsDynamicLight.getShipOccluderList().size(),
                org.valkyrienskies.mod.common.render.light.VsDynamicLight.getShipOccluderList().describe());
            case "ships" -> {
                final StringBuilder client = new StringBuilder();
                for (final var ship : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(minecraft.level).getLoadedShips()) {
                    client.append(' ').append(ship.getId());
                }
                final MinecraftServer server = minecraft.getSingleplayerServer();
                final StringBuilder all = new StringBuilder();
                if (server != null) {
                    for (final var ship : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server).getAllShips()) {
                        all.append(' ').append(ship.getId()).append('@').append(ship.getTransform().getPositionInWorld());
                    }
                }
                LOGGER.info("[autotest] ships client loaded:{} | server all:{}", client, all);
            }
            case "dump_blocks" -> dumpBlocks(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]), Integer.parseInt(inst[6]), Integer.parseInt(inst[7]));
            case "shipify" -> shipifyBox(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[2]), Integer.parseInt(inst[3]), Integer.parseInt(inst[4]));
            case "shipify_box" -> shipifyBox(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]), Integer.parseInt(inst[6]), Integer.parseInt(inst[7]));
            // assemble_box <the same>: as the assembler items do it (ShipAssembler), where shipify_box is the classic one's way.
            case "assemble_box" -> assembleBox(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]), Integer.parseInt(inst[6]), Integer.parseInt(inst[7]));
            // fuzz_blocks <seed> <percent odd> <x0> <y0> <z0> <x1> <y1> <z1>: fills a box with plain blocks and, among them, any
            // blocks of the game in any state. The same seed gives the same box.
            case "fuzz_blocks" -> fuzzBlocks(minecraft, Long.parseLong(inst[2]), Integer.parseInt(inst[3]), boxOf(inst, 4));
            // assemble_some <name> <seed> <percent> <box>: makes that share of the box's blocks a ship, then dump_state's it at once
            case "assemble_some" -> assembleSome(minecraft, inst[2], Long.parseLong(inst[3]), Integer.parseInt(inst[4]),
                boxOf(inst, 5));
            // bulk_from <n>: from how many buried blocks on they are moved section by section
            case "stop_recording" -> stopRecording();
            case "bulk_from" -> bulkFrom(Integer.parseInt(inst[2]));
            // client_same <box>: how far the client's world is from the server's there: blocks, heights, light
            case "client_same" -> clientSame(minecraft, boxOf(inst, 2));
            // scale_ships <first> <last> <scale> <x> <y> <z> <spacing>: scales those of the ships made so far, and stands them in a
            // square around the point, resting on its height
            case "scale_ships" -> scaleShips(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Double.parseDouble(inst[4]), Double.parseDouble(inst[5]), Double.parseDouble(inst[6]),
                Double.parseDouble(inst[7]), Double.parseDouble(inst[8]));
            // tick_cost <label> <ticks>: how long the client's and the server's ticks take, and what in, to autotest-tick-<label>.jfr
            case "tick_cost" -> TickCost.start(inst[2], Integer.parseInt(inst[3]));
            // dump_state <name> <box>: every block of the box and of every ship made so far, with its data, light and ticks,
            // to autotest-state-<name>.txt, for comparing two versions of the assembly
            case "dump_state" -> {
                final var box = boxOf(inst, 3);
                final ResourceKey<Level> dimension = minecraft.level.dimension();
                minecraft.getSingleplayerServer().execute(() ->
                    dumpState(minecraft.getSingleplayerServer().getLevel(dimension), inst[2], box, true));
            }
            case "use_shipified" -> useShipified(Integer.parseInt(inst[2]));
            case "steady_light" -> steadyLight = true;
            case "flat_textures" -> flatTextures(minecraft, inst);
            case "sky_row" -> skyRow(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]));
            case "sky_column" -> skyColumn(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]));
            case "flood_probe" -> floodProbe(Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]));
            case "emitter" -> setEmitter(minecraft, "on".equalsIgnoreCase(inst[2]));
            case "plate_ship" -> spawnPlateShip(minecraft, Integer.parseInt(inst[2]),
                Integer.parseInt(inst[3]), Integer.parseInt(inst[4]), Integer.parseInt(inst[5]),
                inst.length > 6 ? Double.parseDouble(inst[6]) : 0.0,
                inst.length > 7 ? Double.parseDouble(inst[7]) : 0.0);
            case "light_shaft" -> spawnShaftShip(minecraft, Integer.parseInt(inst[2]),
                Integer.parseInt(inst[3]), Integer.parseInt(inst[4]), Integer.parseInt(inst[5]),
                blockByName(inst[6]));
            case "fps" -> LOGGER.info("[autotest] fps {}: {}", inst.length > 1 ? inst[1] : "", minecraft.getFps());
            case "fluid_info" -> {
                final var camera = minecraft.gameRenderer.getMainCamera();
                final var at = BlockPos.containing(camera.getPosition());
                final var fluid = minecraft.level.getFluidState(at);
                LOGGER.info("[autotest] fluid_info camera={} world fluid={} dry={} eye={}", camera.getPosition(),
                    BuiltInRegistries.FLUID.getKey(fluid.getType()), org.valkyrienskies.mod.common.fluid.CameraFluidState
                        .sample(minecraft.level, camera.getPosition(), fluid, true).dryDomain(), camera.getFluidInCamera());
            }
            case "renderer" -> {
                final var renderer = org.valkyrienskies.mod.common.config.ShipRenderer.valueOf(inst[2]);
                switchRenderer(minecraft, renderer);
                LOGGER.info("[autotest] renderer {}", renderer);
            }
            // compare <label> <rounds> <frames> <name=DEFINE+DEFINE|name=>...
            case "compare" -> FrameTimer.compare(inst[2], Integer.parseInt(inst[3]), Integer.parseInt(inst[4]),
                java.util.Arrays.copyOfRange(inst, 5, inst.length));
            // ship_indirect on|off: whether ships are drawn together (VsShipDrawList), as if the GL context could not.
            case "ship_indirect" -> {
                try {
                    final var field = org.valkyrienskies.mod.compat.sodium.shader.VsShipDrawList.class.getDeclaredField("available");
                    field.setAccessible(true);
                    field.set(null, "on".equalsIgnoreCase(inst[2]) ? null : Boolean.FALSE);
                } catch (final ReflectiveOperationException e) {
                    throw new IllegalStateException("ship_indirect", e);
                }
                LOGGER.info("[autotest] ship_indirect {}: {}", inst[2],
                    org.valkyrienskies.mod.compat.sodium.shader.VsShipDrawList.isAvailable());
            }
            case "shader_defines" -> shaderDefines(inst.length > 2 ? join(inst, 2) : "");
            case "ship_field" -> spawnShipField(minecraft, Integer.parseInt(inst[2]), Integer.parseInt(inst[3]),
                Integer.parseInt(inst[4]), Integer.parseInt(inst[5]), Integer.parseInt(inst[6]), Integer.parseInt(inst[7]),
                blockByName(inst[8]));
            case "ship_material" -> ShipImageHooks.material(inst);
            case "ship_mask" -> ShipImageHooks.mask(inst[2]);
            case "ship_portal" -> ShipImageHooks.portal(minecraft, inst);
            case "ship_stop_at" -> ShipImageHooks.stopAt(minecraft, lightShip, Double.parseDouble(inst[2]));
            case "split_info" -> ShipImageHooks.splitInfo(minecraft);
            case "frames" ->
                FrameTimer.start(inst[2], Integer.parseInt(inst[3]), inst.length > 4 && inst[4].equals("jfr"));
            case "vs_config" -> setVsConfig(inst[2], Boolean.parseBoolean(inst[3]));
            case "perf" -> logPerf(minecraft, inst.length > 2 ? inst[2] : "");
            case "drag_ship" -> {
                dragSpin = inst.length < 8 ? null : new org.joml.Quaterniond().rotationYXZ(
                    java.lang.Math.toRadians(Double.parseDouble(inst[5])), java.lang.Math.toRadians(Double.parseDouble(inst[6])),
                    java.lang.Math.toRadians(Double.parseDouble(inst[7])));
                dragDelta = new org.joml.Vector3d(
                    Double.parseDouble(inst[2]), Double.parseDouble(inst[3]), Double.parseDouble(inst[4]));
            }
            case "ride" -> Film.ride = new double[] {Double.parseDouble(inst[2]), Double.parseDouble(inst[3]),
                Double.parseDouble(inst[4]), Double.parseDouble(inst[5]), Double.parseDouble(inst[6])};
            case "ride_stop" -> Film.ride = null;
            case "film" -> Film.start(inst[2], Integer.parseInt(inst[3]), inst.length > 4 ? Integer.parseInt(inst[4]) : 1);
            case "drag_stop" -> dragDelta = null;
            case "drift_ship" -> driftShip(minecraft,
                Double.parseDouble(inst[2]), Double.parseDouble(inst[3]), Double.parseDouble(inst[4]));
            case "move_ship" -> moveShip(minecraft,
                Double.parseDouble(inst[2]), Double.parseDouble(inst[3]), Double.parseDouble(inst[4]));
            default -> throw new IllegalArgumentException("unknown hook: " + inst[1]);
        }
    }

    /**
     * {@code frames <label> <count> [jfr]}: times the next count frames and logs medians in milliseconds. frame is start
     * to start; cpu is the CPU time the render thread spends in the frame up to the buffer swap; gpu is from the GPU
     * reaching the frame's first command to finishing its last, which includes any wait for commands. A frame that takes
     * its cpu time is held up by the CPU, one that takes its gpu time while cpu is well below by the GPU.
     *
     * <p>The GL error log is off meanwhile: it makes every GL call synchronous. jfr also records a CPU profile, to
     * autotest-<label>.jfr in the run directory.
     */
    private static final class FrameTimer {
        private static final int WARMUP = 60;
        private static final java.lang.management.ThreadMXBean THREADS =
            java.lang.management.ManagementFactory.getThreadMXBean();
        private static String label;
        private static int remaining;
        private static int skip;
        private static long lastStart;
        private static long cpuStart;
        private static int[] open;
        private static double[] frame, cpu;
        private static int count;
        private static final List<int[]> queries = new ArrayList<>();
        private static jdk.jfr.Recording recording;

        static void start(final String name, final int frames, final boolean jfr) {
            label = name;
            remaining = frames;
            skip = WARMUP;
            lastStart = 0L;
            open = null;
            frame = new double[frames];
            cpu = new double[frames];
            count = 0;
            queries.clear();
            org.lwjgl.opengl.GL11C.glDisable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS);
            org.lwjgl.opengl.GL11C.glDisable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT);
            if (!jfr) return;
            try {
                recording = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"));
                recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(1));
                recording.enable("jdk.NativeMethodSample").withPeriod(java.time.Duration.ofMillis(1));
                recording.start();
            } catch (final java.io.IOException | java.text.ParseException e) {
                throw new IllegalStateException("frames: no JFR recording", e);
            }
        }

        static boolean running() {
            return label != null || !turns.isEmpty();
        }

        /** What {@link #compare} has left to time: a variant's name and its defines. */
        private static final java.util.ArrayDeque<String[]> turns = new java.util.ArrayDeque<>();
        private static final java.util.Map<String, List<double[]>> results = new java.util.LinkedHashMap<>();
        private static String compareLabel;
        private static int compareFrames;

        /**
         * Times shader variants (see {@link #shaderDefines}) in short turns, round after round, so that load from other
         * programs on the GPU falls on all of them alike, and logs for each the 10th percentile and the median. The 10th
         * percentile is the one to compare: those are the frames nothing else got in the way of. Every variant's programs
         * must have been built already.
         */
        static void compare(final String name, final int rounds, final int frames, final String[] variants) {
            compareLabel = name;
            compareFrames = frames;
            results.clear();
            for (int round = 0; round < rounds; round++) {
                for (int i = 0; i < variants.length; i++) {
                    final String[] parts = variants[(i + round) % variants.length].split("=", 2);
                    turns.add(new String[] {parts[0], parts.length < 2 ? "" : parts[1].replace('+', ' ')});
                }
            }
            nextTurn();
        }

        private static void nextTurn() {
            final String[] turn = turns.peek();
            shaderDefines(turn[1]);
            start(turn[0], compareFrames, false);
            skip = 4;
        }

        private static void endTurn(final double[] frames, final double[] cpus, final double[] gpus) {
            final List<double[]> all = results.computeIfAbsent(turns.remove()[0], k -> new ArrayList<>());
            for (int i = 0; i < frames.length; i++) all.add(new double[] {frames[i], cpus[i], gpus[i]});
            if (!turns.isEmpty()) {
                nextTurn();
                return;
            }
            results.forEach((name, rows) -> LOGGER.info("[autotest] compare {}_{}: frame={}/{} cpu={}/{} gpu={}/{} n={}",
                compareLabel, name, rank(rows, 0, 0.1), rank(rows, 0, 0.5), rank(rows, 1, 0.1), rank(rows, 1, 0.5),
                rank(rows, 2, 0.1), rank(rows, 2, 0.5), rows.size()));
        }

        private static String rank(final List<double[]> rows, final int column, final double q) {
            final double[] sorted = rows.stream().mapToDouble(row -> row[column]).sorted().toArray();
            return String.format(Locale.ROOT, "%.3f", sorted[(int) (sorted.length * q)]);
        }

        static void onRenderTick(final TickEvent.RenderTickEvent event) {
            if (label == null) return;
            if (event.phase == TickEvent.Phase.START) {
                final long now = System.nanoTime();
                if (skip > 0) {
                    skip--;
                    return;
                }
                if (lastStart != 0L) frame[count++] = (now - lastStart) / 1.0e6;
                if (count == remaining) {
                    finish();
                    return;
                }
                lastStart = now;
                cpuStart = THREADS.getCurrentThreadCpuTime();
                open = new int[] {org.lwjgl.opengl.GL15C.glGenQueries(), org.lwjgl.opengl.GL15C.glGenQueries()};
                org.lwjgl.opengl.GL33C.glQueryCounter(open[0], org.lwjgl.opengl.GL33C.GL_TIMESTAMP);
            } else if (open != null) {
                org.lwjgl.opengl.GL33C.glQueryCounter(open[1], org.lwjgl.opengl.GL33C.GL_TIMESTAMP);
                cpu[count] = (THREADS.getCurrentThreadCpuTime() - cpuStart) / 1.0e6;
                queries.add(open);
                open = null;
            }
        }

        private static void finish() {
            final double[] gpu = new double[queries.size()];
            for (int i = 0; i < gpu.length; i++) {
                final int[] q = queries.get(i);
                gpu[i] = (org.lwjgl.opengl.GL33C.glGetQueryObjectui64(q[1], org.lwjgl.opengl.GL15C.GL_QUERY_RESULT)
                    - org.lwjgl.opengl.GL33C.glGetQueryObjectui64(q[0], org.lwjgl.opengl.GL15C.GL_QUERY_RESULT)) / 1.0e6;
                org.lwjgl.opengl.GL15C.glDeleteQueries(q);
            }
            if (recording != null) {
                try {
                    recording.stop();
                    recording.dump(java.nio.file.Path.of("autotest-" + label + ".jfr"));
                } catch (final java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                } finally {
                    recording.close();
                    recording = null;
                }
            }
            final String name = label;
            label = null;
            if (!turns.isEmpty()) {
                endTurn(frame, cpu, gpu);
                if (running()) return;
            } else {
                LOGGER.info("[autotest] frames {}: frame={} cpu={} gpu={} n={}", name, median(frame), median(cpu),
                    median(gpu), count);
            }
            org.lwjgl.opengl.GL11C.glEnable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT);
            org.lwjgl.opengl.GL11C.glEnable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS);
        }

        private static String median(final double[] values) {
            final double[] sorted = values.clone();
            java.util.Arrays.sort(sorted);
            return String.format(Locale.ROOT, "%.3f", sorted[sorted.length / 2]);
        }
    }

    /**
     * {@code perf <label>}: client fps, the integrated server's mean tick time, and how many double transforms vs-core's
     * GuardedShipMatrix has seen (DoubleTransformWarnings.count, read reflectively since only that core branch has it;
     * "n/a" otherwise).
     */
    private static void logPerf(final Minecraft minecraft, final String label) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        String doubles = "n/a";
        try {
            final Class<?> warnings = Class.forName("org.valkyrienskies.core.impl.bodies.properties.DoubleTransformWarnings");
            doubles = String.valueOf(warnings.getField("count").get(null));
        } catch (final ReflectiveOperationException ignored) {
        }
        LOGGER.info("[autotest] perf {}: fps={} mspt={} doubleTransforms={}", label, minecraft.getFps(),
            server == null ? "n/a" : String.format(Locale.ROOT, "%.2f", server.getAverageTickTime()), doubles);
    }

    private static Block blockByName(final String name) {
        return BuiltInRegistries.BLOCK.get(new ResourceLocation(name));
    }

    /**
     * Builds a 3x3x3 hull with {@code emitter} sealed at its centre and assembles it into a ship.
     *
     * <p>The whole box is laid down in world space and assembled in one go, so every block lands in the ship's own
     * shipyard chunks. Building part of it afterwards would put blocks outside the chunks the client is told
     * about, and the client would then only ever see a fragment of the ship.
     */
    /** Ships spawned by {@code portrait_ship}, by the name the script gave them, for {@code portrait ship=<name>}. */
    private static final java.util.Map<String, Long> namedShips = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * {@code portrait_ship <name> <x> <y> <z>}: a 3x3 stone deck carrying a chest, a stained-glass block and
     * a two-high plank post, assembled into a static ship and remembered under the name.
     *
     * <p>Each piece is there to be checked: the chest is a block entity, which the chunk mesh does not draw,
     * so it shows only when a portrait renders block entities; the glass is the translucent layer an
     * opaque-only portrait leaves out; and the post makes the hull asymmetric, so a portrait that followed
     * the world rotation would show a different silhouette instead of the same cube turned in place. The
     * last one spawned becomes the {@code rotate_ship} target.
     */
    private static void spawnPortraitShip(final Minecraft minecraft, final String name, final int x, final int y,
        final int z) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("portrait_ship: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            final java.util.function.BiConsumer<BlockPos, Block> put = (pos, block) -> {
                level.setBlock(pos, block.defaultBlockState(), 3);
                blocks.add(pos.getX(), pos.getY(), pos.getZ());
            };
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    put.accept(new BlockPos(x + dx, y, z + dz), Blocks.STONE);
                }
            }
            put.accept(new BlockPos(x - 1, y + 1, z - 1), Blocks.CHEST);
            put.accept(new BlockPos(x + 1, y + 1, z - 1), Blocks.RED_STAINED_GLASS);
            put.accept(new BlockPos(x + 1, y + 1, z + 1), Blocks.OAK_PLANKS);
            put.accept(new BlockPos(x + 1, y + 2, z + 1), Blocks.OAK_PLANKS);
            final ServerShip ship = ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            namedShips.put(name, ship.getId());
            lightShip = ship;
            LOGGER.info("[autotest] portrait_ship {} id={} world=({},{},{})", name, ship.getId(), x, y, z);
        });
    }

    /** Switches a client lighting option in memory, so one run can compare settings on the same scene. */
    private static void setVsConfig(final String key, final boolean value) {
        final var config = org.valkyrienskies.mod.common.config.VSGameConfig.CLIENT;
        switch (key) {
            case "shipShadows" -> config.setShipShadows(value);
            case "shipsBlockWorldLight" -> config.setShipsBlockWorldLight(value);
            case "gpuDynamicLightFlood" -> config.setGpuDynamicLightFlood(value);
            case "dynamicShipToWorldLighting" -> config.setDynamicShipToWorldLighting(value);
            case "dynamicShipLighting" -> config.setDynamicShipLighting(value);
            case "dynamicShipBiomeTinting" -> config.setDynamicShipBiomeTinting(value);
            case "betterVanillaShipShading" -> config.setBetterVanillaShipShading(value);
            default -> throw new IllegalArgumentException("vs_config: unknown key " + key);
        }
        LOGGER.info("[autotest] vs_config {}={}", key, value);
    }

    /**
     * {@code block_ship <name> <x> <y> <z> <block> [size]}: a size^3 cube of one block's default state (size 3 unless
     * given), its low corner at (x, y, z), as a static ship named for {@code portrait ship=<name>}. One uniformly
     * textured block makes a portrait whose covered pixels fall into one brightness per face direction.
     */
    private static void spawnBlockShip(final Minecraft minecraft, final String name, final int x, final int y,
        final int z, final Block block, final int size) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("block_ship: no integrated server");
        }
        if (block == Blocks.AIR) {
            throw new IllegalArgumentException("block_ship: unknown block");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int dx = 0; dx < size; dx++) {
                for (int dy = 0; dy < size; dy++) {
                    for (int dz = 0; dz < size; dz++) {
                        final BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
                        level.setBlock(pos, block.defaultBlockState(), 3);
                        blocks.add(pos.getX(), pos.getY(), pos.getZ());
                    }
                }
            }
            final ServerShip ship = ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            namedShips.put(name, ship.getId());
            lightShip = ship;
            lightShipSpawnPos = new org.joml.Vector3d(ship.getTransform().getPositionInWorld());
            LOGGER.info("[autotest] block_ship {} id={} block={} size={} world=({},{},{})", name, ship.getId(),
                BuiltInRegistries.BLOCK.getKey(block), size, x, y, z);
        });
    }

    /** The SodiumCompat of the Sodium that is loaded. */
    private static Class<?> sodiumCompat() {
        return switch (org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin.getSodiumGeneration()) {
            case LEGACY -> org.valkyrienskies.mod.compat.sodium.SodiumCompat.class;
            case MODERN -> org.valkyrienskies.mod.compat.sodium09.SodiumCompat.class;
            case NONE -> throw new IllegalStateException("needs Sodium");
        };
    }

    /** Switches now, not in the next frame, and keeps the chunk programs a switch would delete: they take long to build. */
    @SuppressWarnings("unchecked")
    private static void switchRenderer(final Minecraft minecraft, final org.valkyrienskies.mod.common.config.ShipRenderer renderer) {
        org.valkyrienskies.mod.common.config.VSGameConfig.CLIENT.setDefaultRenderer(renderer);
        try {
            final List<java.util.Map<Object, Object>> live = new ArrayList<>(), kept = new ArrayList<>();
            for (final String name : new String[] {"cachedPrograms", "cachedWorldPrograms"}) {
                final var field = sodiumCompat().getDeclaredField(name);
                field.setAccessible(true);
                final var programs = (java.util.Map<Object, Object>) field.get(null);
                live.add(programs);
                kept.add(new java.util.HashMap<>(programs));
                programs.clear();
            }
            org.valkyrienskies.mod.common.render.ShipRenderConfig.update(minecraft.level);
            for (int i = 0; i < live.size(); i++) live.get(i).putAll(kept.get(i));
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException("renderer: SodiumCompat's program caches", e);
        }
    }

    private static final java.util.Map<String, java.util.Map<Object, Object>> SHIP_PROGRAMS = new java.util.HashMap<>();
    private static String shaderDefines = "";

    /**
     * {@code shader_defines [name...]}: draws ships with programs built with these defines (VsShaderSource.DEFINES_PROPERTY).
     * Programs once built are kept and swapped back in, since the driver takes many seconds to build one. Terrain keeps
     * the programs it has. A renderer or config switch deletes the ones in use, so do those first.
     */
    @SuppressWarnings("unchecked")
    private static void shaderDefines(final String defines) {
        try {
            final var field = sodiumCompat().getDeclaredField("cachedPrograms");
            field.setAccessible(true);
            final var programs = (java.util.Map<Object, Object>) field.get(null);
            SHIP_PROGRAMS.put(shaderDefines, new java.util.HashMap<>(programs));
            programs.clear();
            programs.putAll(SHIP_PROGRAMS.getOrDefault(defines, java.util.Map.of()));
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException("shader_defines: SodiumCompat.cachedPrograms", e);
        }
        shaderDefines = defines;
        System.setProperty("vs.shader.defines", defines);
        if (FrameTimer.turns.isEmpty()) LOGGER.info("[autotest] shader_defines [{}]", defines);
    }

    /**
     * {@code ship_field <columns> <rows> <size> <x> <y> <z> <block>}: two walls of columns * rows cubes of size^3 facing
     * -z, half a cube between them, each turned its own way. The second wall stands behind the gaps of the first, whose low
     * corner is at (x, y, z).
     */
    private static void spawnShipField(final Minecraft minecraft, final int columns, final int rows, final int size,
        final int x, final int y, final int z, final Block block) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final String dimensionId = org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(level);
            final var shipWorld = (org.valkyrienskies.core.api.world.ServerShipWorld)
                org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
            final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
            final int step = size * 3 / 2;
            for (int i = 0; i < 2 * columns * rows; i++) {
                final int back = i / (columns * rows), wz = z + back * step;
                final int bx = x + (i % columns) * step + back * step / 2, by = y + (i / columns % rows) * step + back * step / 2;
                final DenseBlockPosSet blocks = new DenseBlockPosSet();
                for (int dx = 0; dx < size; dx++) {
                    for (int dy = 0; dy < size; dy++) {
                        for (int dz = 0; dz < size; dz++) {
                            level.setBlock(new BlockPos(bx + dx, by + dy, wz + dz), block.defaultBlockState(), 2);
                            blocks.add(bx + dx, by + dy, wz + dz);
                        }
                    }
                }
                final ServerShip ship = ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(bx, by, wz), blocks, level);
                ship.setStatic(true);
                core.teleportShip(shipWorld, ship, core.newShipTeleportData(ship.getTransform().getPositionInWorld(),
                    new org.joml.Quaterniond().rotateYXZ(i * 0.7, 0.3 * (i % 3 - 1), 0.2 * (i % 5 - 2)),
                    new org.joml.Vector3d(), new org.joml.Vector3d(), dimensionId, null, null));
            }
            LOGGER.info("[autotest] ship_field: {} ships of {}^3", 2 * columns * rows, size);
        });
    }

    private static void spawnLightShip(final Minecraft minecraft, final int x, final int y, final int z,
        final Block emitter) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("light_ship: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        final BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
                        final boolean centre = dx == 0 && dy == 0 && dz == 0;
                        level.setBlock(pos, (centre ? emitter : Blocks.STONE).defaultBlockState(), 3);
                        blocks.add(pos.getX(), pos.getY(), pos.getZ());
                    }
                }
            }
            final ServerShip ship =
                ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            lightShip = ship;
            lightShipEmitter = emitter;
            lightShipSpawnPos = new org.joml.Vector3d(ship.getTransform().getPositionInWorld());
            // Find the emitter by scanning the ship's shipyard AABB rather than deriving it from the
            // centre of rotation. The centre of rotation is the centre of MASS, which is only the same
            // block by coincidence for a uniform box, and is not the same block at all once the ship is
            // built differently — deriving it that way made the `hull` hook edit an arbitrary block and
            // silently do nothing, so every sealed/open screenshot pair came out identical.
            lightShipCentre = null;
            final org.joml.primitives.AABBic aabb = ship.getShipAABB();
            if (aabb != null) {
                outer:
                for (int sx = aabb.minX(); sx < aabb.maxX(); sx++) {
                    for (int sy = aabb.minY(); sy < aabb.maxY(); sy++) {
                        for (int sz = aabb.minZ(); sz < aabb.maxZ(); sz++) {
                            final BlockPos p = new BlockPos(sx, sy, sz);
                            if (level.getBlockState(p).is(emitter)) {
                                lightShipCentre = p;
                                break outer;
                            }
                        }
                    }
                }
            }
            if (lightShipCentre != null) lightShipFloors.add(lightShipCentre.below());
            LOGGER.info("[autotest] light_ship id={} world=({},{},{}) emitterShipyardPos={} emitter={}",
                ship.getId(), x, y, z, lightShipCentre, emitter);
            if (lightShipCentre == null) {
                LOGGER.error("[autotest] light_ship: emitter {} not found in the ship's shipyard AABB {}",
                    emitter, aabb);
            }
        });
    }

    /**
     * Builds a 17x17 grass platform and assembles it into a static ship.
     * The broad top face provides a deterministic biome-tint screenshot ROI.
     */
    private static void spawnBiomeShip(
        final Minecraft minecraft,
        final int x,
        final int y,
        final int z
    ) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("biome_ship: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int dx = -8; dx <= 8; dx++) {
                for (int dz = -8; dz <= 8; dz++) {
                    final BlockPos grass = new BlockPos(x + dx, y, z + dz);
                    final BlockPos dirt = grass.below();
                    level.setBlock(grass, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
                    level.setBlock(dirt, Blocks.DIRT.defaultBlockState(), 3);
                    blocks.add(grass.getX(), grass.getY(), grass.getZ());
                    blocks.add(dirt.getX(), dirt.getY(), dirt.getZ());
                }
            }
            final ServerShip ship =
                ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            lightShip = ship;
            lightShipSpawnPos =
                new org.joml.Vector3d(ship.getTransform().getPositionInWorld());
            LOGGER.info(
                "[autotest] biome_ship id={} world=({},{},{}) shipyardAabb={}",
                ship.getId(), x, y, z, ship.getShipAABB()
            );
        });
    }

    /** Opens or closes the centre block of the light ship's hull floor, in shipyard space. */
    private static void setHull(final Minecraft minecraft, final boolean open) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || lightShipCentre == null) {
            throw new IllegalStateException("hull: no light ship spawned yet");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final BlockPos floor = lightShipCentre.below();
            final var before = level.getBlockState(floor).getBlock();
            level.setBlock(floor, (open ? Blocks.AIR : Blocks.STONE).defaultBlockState(), 3);
            final var after = level.getBlockState(floor).getBlock();
            LOGGER.info("[autotest] hull {} at shipyard {}: {} -> {}{}",
                open ? "OPEN" : "CLOSED", floor, before, after,
                before == after ? "  *** NO-OP: the hull did not change ***" : "");
        });
    }

    /**
     * Yaw/pitch/roll the light ship in degrees, keeping its position, to exercise the rotated path.
     *
     * <p>Takes exactly the route {@code /vs teleport} takes — build a {@code ShipTeleportData}, hand it
     * to {@code vsCore.teleportShip} — and touches nothing else, {@code setStatic} included.
     *
     * <p>Two things make this hook easy to believe wrongly. A teleport is applied by the PHYSICS tick,
     * not by this call, so the rotation read back here is still the old one; only a {@code wait} plus
     * {@code ship_light_info} proves the ship turned. And anything thrown in here would otherwise take
     * the server thread down quietly while the client kept rendering a perfectly normal-looking frame,
     * so every measurement after it would be of an unrotated ship. Hence the catch-and-log.
     */
    private static void rotateShip(final Minecraft minecraft, final double yawDeg, final double pitchDeg,
        final double rollDeg) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || lightShip == null) {
            throw new IllegalStateException("rotate_ship: no light ship spawned yet");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            try {
                final ServerLevel serverLevel = server.getLevel(dimension);
                final String dimensionId = org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(serverLevel);
                final org.joml.Quaterniond rot = new org.joml.Quaterniond()
                    .rotateY(java.lang.Math.toRadians(yawDeg))
                    .rotateX(java.lang.Math.toRadians(pitchDeg))
                    .rotateZ(java.lang.Math.toRadians(rollDeg));
                final org.valkyrienskies.core.api.world.ServerShipWorld shipWorld =
                    (org.valkyrienskies.core.api.world.ServerShipWorld)
                        org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
                final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
                LOGGER.info("[autotest] rotate_ship id={} static={} yaw={} pitch={} roll={} rotBefore={}",
                    lightShip.getId(), lightShip.isStatic(), yawDeg, pitchDeg, rollDeg,
                    lightShip.getTransform().getShipToWorldRotation());
                // newVel and newOmega are @NotNull in the core API even though the Kotlin declaration
                // gives them defaults, so a Java caller passing null gets an NPE out of the intrinsic
                // null check -- which is what silently defeated this hook. Zero is the right value for
                // a test ship anyway; the trailing three are genuinely nullable.
                core.teleportShip(shipWorld, lightShip, core.newShipTeleportData(
                    lightShip.getTransform().getPositionInWorld(), rot,
                    new org.joml.Vector3d(), new org.joml.Vector3d(), dimensionId, null, null));
                LOGGER.info("[autotest] rotate_ship queued; applies on a later physics tick");
            } catch (final Throwable t) {
                LOGGER.error("[autotest] rotate_ship FAILED -- every later measurement is of an "
                    + "UNROTATED ship", t);
            }
        });
    }

    /**
     * Park the ship at its spawn position plus {@code (dx, dy, dz)}, keeping whatever rotation it has.
     *
     * <p>Fractional deltas are the point: they take the ship off the world block lattice, which is the
     * other case where mapping ship voxels onto world cells stops being one-to-one. Offsets are applied
     * to the SPAWN position rather than the current one so repeated calls in a script cannot drift.
     */
    private static void moveShip(final Minecraft minecraft, final double dx, final double dy,
        final double dz) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || lightShip == null || lightShipSpawnPos == null) {
            throw new IllegalStateException("move_ship: no light ship spawned yet");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            try {
                final ServerLevel serverLevel = server.getLevel(dimension);
                final String dimensionId = org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(serverLevel);
                final org.joml.Vector3d target = new org.joml.Vector3d(lightShipSpawnPos).add(dx, dy, dz);
                final org.valkyrienskies.core.api.world.ServerShipWorld shipWorld =
                    (org.valkyrienskies.core.api.world.ServerShipWorld)
                        org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
                final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
                core.teleportShip(shipWorld, lightShip, core.newShipTeleportData(
                    target, lightShip.getTransform().getShipToWorldRotation(),
                    new org.joml.Vector3d(), new org.joml.Vector3d(), dimensionId, null, null));
                LOGGER.info("[autotest] move_ship id={} delta=({} {} {}) -> target={} queued",
                    lightShip.getId(), dx, dy, dz, target);
            } catch (final Throwable t) {
                LOGGER.error("[autotest] move_ship FAILED -- every later measurement is of a ship that "
                    + "did NOT move", t);
            }
        });
    }

    /**
     * Set the ship moving under its own steam at {@code (vx, vy, vz)} blocks/second, dropping static so
     * the physics pipeline will actually carry it.
     *
     * <p>Real velocity rather than a teleport per tick: a teleport every tick moves the ship in visible
     * 20 Hz steps, which is itself stepped motion and would be indistinguishable from the flicker the
     * test is looking for. Under velocity the render transform interpolates every frame, which is the
     * condition a player actually sees.
     */
    /** The last drift_ship, for ship_stop_at to give another push with. */
    static double[] lastDrift;

    static void driftShip(final Minecraft minecraft, final double vx, final double vy,
        final double vz) {
        lastDrift = new double[] {vx, vy, vz};
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || lightShip == null) {
            throw new IllegalStateException("drift_ship: no light ship spawned yet");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            try {
                final ServerLevel serverLevel = server.getLevel(dimension);
                final String dimensionId = org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(serverLevel);
                final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
                final org.valkyrienskies.core.api.world.ServerShipWorld shipWorld =
                    (org.valkyrienskies.core.api.world.ServerShipWorld)
                        org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
                lightShip.setStatic(false);
                core.teleportShip(shipWorld, lightShip, core.newShipTeleportData(
                    lightShip.getTransform().getPositionInWorld(),
                    lightShip.getTransform().getShipToWorldRotation(),
                    new org.joml.Vector3d(vx, vy, vz), new org.joml.Vector3d(),
                    dimensionId, null, null));
                LOGGER.info("[autotest] drift_ship id={} vel=({} {} {}) static now false",
                    lightShip.getId(), vx, vy, vz);
            } catch (final Throwable t) {
                LOGGER.error("[autotest] drift_ship FAILED -- the ship is NOT moving", t);
            }
        });
    }

    /**
     * Dump vanilla's BLOCK light through the ship's shipyard volume, on the CLIENT.
     *
     * <p>Everything downstream assumes the vanilla light engine has already flooded light inside a ship
     * -- through its apertures, stopped by its hull, in the ship's own grid. Shipyard chunks sit
     * millions of blocks from the player, so that is worth confirming rather than assuming: if these
     * read 0, the light engine is not running there and nothing built on it can work.
     */
    /**
     * Reads the GPU light flood back along world x in [x0, x1] at (y, z): per block, whether the world light
     * storage marks it solid (what the flood bakes as terrain), and the packed flood output's blocker bit and
     * light, in levels. "-" for an untracked section.
     */
    private static void floodProbe(final int x0, final int y, final int z, final int x1) {
        final var world = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getLightStorage();
        final var flood = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getWorldFromShipStorage();
        final StringBuilder row = new StringBuilder();
        for (int x = x0; x <= x1; x++) {
            final int sx = x >> 4, sy = y >> 4, sz = z >> 4;
            final int bit = ((x & 15) + 1) + ((z & 15) + 1) * 18 + ((y & 15) + 1) * 324;
            final int wi = world.lookupSection(sx, sy, sz);
            final int fi = flood.lookupSection(sx, sy, sz);
            final String worldSolid = wi < 0 ? "-" : (readInt(world.sectionsBufferId(),
                (long) wi * 1641 + (bit >> 5)) >>> (bit & 31) & 1) == 1 ? "#" : ".";
            String floodText = "-";
            if (fi >= 0) {
                final int solid = readInt(flood.sectionsBufferId(), (long) fi * VsWorldFromShipLightStorage.SECTION_SIZE_INTS + (bit >> 5)) >>> (bit & 31) & 1;
                final int light = readInt(flood.sectionsBufferId(), (long) fi * VsWorldFromShipLightStorage.SECTION_SIZE_INTS + 183 + (bit >> 2))
                    >>> ((bit & 3) * 8) & 0xFF;
                // The GPU flood stores 16ths of a level; the CPU BFS a level in the low nibble, occluder above it.
                final double level = flood.isGpuMode() ? light / 16.0 : (light & 0xF);
                floodText = (solid == 1 ? "#" : "") + String.format(Locale.ROOT, "%.1f", level);
            }
            row.append(String.format(Locale.ROOT, " x%d:w%s f%s", x, worldSolid, floodText));
        }
        LOGGER.info("[autotest] flood_probe y={} z={} {}:{}", y, z, flood.isGpuMode() ? "gpu" : "cpu", row);
    }

    /**
     * For every loaded client ship, the GPU flood in a cube of radius r around the block holding its render AABB
     * centre, one line per (y, z) row: per block "#" when the world light storage marks it solid, then the
     * flood's light in whole levels as a hex digit ("." for 0, "-" for an untracked section).
     */
    /**
     * A ship in motion, frame by frame. {@code ride dx dy dz yaw pitch} holds the camera that far from the ship's own place in
     * every frame, {@code ride_stop} lets it go; {@code film <name> <count>} keeps the next count frames, one after the other
     * as they are drawn, as {@code <name>_000.png} on. What the settled shots of the other tests cannot show is in these.
     */
    private static final class Film {
        static double[] ride;
        private static String name;
        private static int left;
        private static final List<com.mojang.blaze3d.platform.NativeImage> frames = new ArrayList<>();

        private static int every, wait;

        /** One in {@code every} frames, {@code count} in all. */
        static void start(final String film, final int count, final int every) {
            name = film;
            left = count;
            Film.every = every;
            wait = 0;
        }

        static boolean running() {
            return left > 0 || !frames.isEmpty();
        }

        static void onCamera(final net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles event) {
            final double[] to = ride;
            final Minecraft minecraft = Minecraft.getInstance();
            if (to == null || lightShip == null || minecraft.level == null) return;
            for (final var ship : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(minecraft.level).getLoadedShips()) {
                if (ship.getId() != lightShip.getId()) continue;
                final var at = ship.getRenderTransform().getPositionInWorld();
                try {
                    final var move = net.minecraft.client.Camera.class.getDeclaredMethod("setPosition", double.class, double.class, double.class);
                    move.setAccessible(true);
                    move.invoke(event.getCamera(), at.x() + to[0], at.y() + to[1], at.z() + to[2]);
                } catch (final ReflectiveOperationException e) {
                    throw new IllegalStateException("ride", e);
                }
                event.setYaw((float) to[3]);
                event.setPitch((float) to[4]);
                event.setRoll(0.0f);
            }
        }

        static void onRenderTick(final TickEvent.RenderTickEvent event) {
            if (event.phase != TickEvent.Phase.END || !running()) return;
            if (left > 0) {
                if (wait-- > 0) return;
                wait = every - 1;
                frames.add(Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget()));
                left--;
                return;
            }
            final Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots");
            try {
                Files.createDirectories(dir);
                for (int i = 0; i < frames.size(); i++) {
                    frames.get(i).writeToFile(dir.resolve(String.format(Locale.ROOT, "%s_%03d.png", name, i)));
                    frames.get(i).close();
                }
            } catch (final IOException e) {
                throw new RuntimeException("film", e);
            }
            LOGGER.info("[autotest] film {}: {} frames", name, frames.size());
            frames.clear();
        }
    }

    /** {@code steady_light}: from now on without the flicker vanilla gives all block light, which is random. */
    private static boolean steadyLight;

    private static void holdLight(final Minecraft minecraft) {
        try {
            // Its one float, whatever it is called here.
            for (final var field : net.minecraft.client.renderer.LightTexture.class.getDeclaredFields()) {
                if (field.getType() != float.class || java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                field.setFloat(minecraft.gameRenderer.lightTexture(), 0.0f);
                return;
            }
        } catch (final IllegalAccessException e) {
            throw new IllegalStateException("steady_light", e);
        }
        throw new IllegalStateException("steady_light: LightTexture has no flicker to hold");
    }

    /**
     * {@code flat_textures <block>=<rrggbb>...}: gives block textures one colour, through a resource pack. Then a surface looks
     * the same wherever on it the camera is, and shots of a moving scene can be compared pixel by pixel.
     */
    private static void flatTextures(final Minecraft minecraft, final String[] inst) {
        final Path pack = minecraft.gameDirectory.toPath().resolve("resourcepacks/vs_autotest_flat");
        final Path textures = pack.resolve("assets/minecraft/textures/block");
        try {
            Files.createDirectories(textures);
            Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":15,\"description\":\"autotest\"}}");
            for (int i = 2; i < inst.length; i++) {
                final String[] texture = inst[i].split("=");
                final java.awt.image.BufferedImage image =
                    new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB);
                for (int p = 0; p < 256; p++) image.setRGB(p & 15, p >> 4, Integer.parseInt(texture[1], 16));
                javax.imageio.ImageIO.write(image, "png", textures.resolve(texture[0] + ".png").toFile());
            }
        } catch (final IOException e) {
            throw new RuntimeException("flat_textures", e);
        }
        final var packs = minecraft.getResourcePackRepository();
        packs.reload();
        final var selected = new ArrayList<>(packs.getSelectedIds());
        if (!selected.contains("file/vs_autotest_flat")) selected.add("file/vs_autotest_flat");
        packs.setSelected(selected);
        if (!packs.getSelectedIds().contains("file/vs_autotest_flat")) throw new IllegalStateException("flat_textures: pack not found");
        minecraft.reloadResourcePacks();
    }

    /** {@code sky_row <x0> <x1> <y> <z>}: the sky light there is along a row of cells: the world's own less what ships take away. */
    private static void skyRow(final Minecraft minecraft, final int x0, final int x1, final int y, final int z) {
        final var flood = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getWorldFromShipStorage();
        final StringBuilder row = new StringBuilder();
        for (int x = x0; x <= x1; x++) {
            final int bit = ((x & 15) + 1) + ((z & 15) + 1) * 18 + ((y & 15) + 1) * 324;
            final int fi = flood.lookupSection(x >> 4, y >> 4, z >> 4);
            final double taken = fi < 0 ? 0.0 : (readInt(flood.sectionsBufferId(), (long) fi * VsWorldFromShipLightStorage.SECTION_SIZE_INTS
                + VsWorldFromShipLightStorage.SKY_DEFICIT_START_BYTES / 4 + (bit >> 2)) >>> ((bit & 3) * 8) & 0xFF) / 16.0;
            row.append(String.format(Locale.ROOT, " %.1f", minecraft.level.getBrightness(
                net.minecraft.world.level.LightLayer.SKY, new BlockPos(x, y, z)) - taken));
        }
        LOGGER.info("[autotest] sky_row y={} z={}:{}", y, z, row);
    }

    /**
     * {@code sky_column <x> <z> <top y> <bottom y>}: sky light down a column as the flood has it. Each cell: # for terrain,
     * the world's own level as VsShipLightStorage holds it / the light engine's now, and what ships take away.
     */
    private static void skyColumn(final Minecraft minecraft, final int x, final int z, final int top, final int bottom) {
        final var world = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getLightStorage();
        final var flood = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getWorldFromShipStorage();
        final StringBuilder row = new StringBuilder();
        for (int y = top; y >= bottom; y--) {
            final int bit = ((x & 15) + 1) + ((z & 15) + 1) * 18 + ((y & 15) + 1) * 324;
            final int wi = world.lookupSection(x >> 4, y >> 4, z >> 4), fi = flood.lookupSection(x >> 4, y >> 4, z >> 4);
            final int real = minecraft.level.getBrightness(net.minecraft.world.level.LightLayer.SKY, new BlockPos(x, y, z));
            row.append(' ').append(y).append(':');
            if (wi < 0) row.append('?');
            else {
                if ((readInt(world.sectionsBufferId(), (long) wi * 1641 + (bit >> 5)) >>> (bit & 31) & 1) == 1) row.append('#');
                row.append(readInt(world.sectionsBufferId(), (long) wi * 1641 + 183 + (bit >> 2)) >>> ((bit & 3) * 8 + 4) & 15);
            }
            row.append('/').append(real).append('-');
            if (fi < 0) row.append('?');
            else row.append(Math.round((readInt(flood.sectionsBufferId(), (long) fi * VsWorldFromShipLightStorage.SECTION_SIZE_INTS
                + VsWorldFromShipLightStorage.SKY_DEFICIT_START_BYTES / 4 + (bit >> 2)) >>> ((bit & 3) * 8) & 0xFF) / 1.6) / 10.0);
        }
        LOGGER.info("[autotest] sky_column x={} z={}:{}", x, z, row);
    }

    private static void floodDump(final Minecraft minecraft, final int r, final String plane) {
        final var world = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getLightStorage();
        final var flood = org.valkyrienskies.mod.common.render.light.VsDynamicLight.getWorldFromShipStorage();
        LOGGER.info("[autotest] flood_dump player at {} yaw {} pitch {}", minecraft.player.position(),
            minecraft.player.getYRot(), minecraft.player.getXRot());
        for (final org.valkyrienskies.core.api.ships.ClientShip ship
            : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(minecraft.level).getLoadedShips()) {
            final var aabb = ship.getRenderAABB();
            final int cx = (int) Math.floor((aabb.minX() + aabb.maxX()) / 2);
            final int cy = (int) Math.floor((aabb.minY() + aabb.maxY()) / 2);
            final int cz = (int) Math.floor((aabb.minZ() + aabb.maxZ()) / 2);
            LOGGER.info("[autotest] flood_dump {} ship {} renderAabb={} centre=({}, {}, {}) pos={}", plane, ship.getId(), aabb,
                cx, cy, cz, ship.getRenderTransform().getPositionInWorld());
            for (int y = cy + r; y >= cy - r; y--) {
                for (int z = cz - r; z <= cz + r; z++) {
                    final StringBuilder row = new StringBuilder();
                    for (int x = cx - r; x <= cx + r; x++) {
                        final int bit = ((x & 15) + 1) + ((z & 15) + 1) * 18 + ((y & 15) + 1) * 324;
                        final int wi = world.lookupSection(x >> 4, y >> 4, z >> 4);
                        final int fi = flood.lookupSection(x >> 4, y >> 4, z >> 4);
                        final boolean solid = wi >= 0
                            && (readInt(world.sectionsBufferId(), (long) wi * 1641 + (bit >> 5)) >>> (bit & 31) & 1) == 1;
                        row.append(solid ? '#' : ' ');
                        if (fi < 0) {
                            row.append('-');
                        } else {
                            final long base = (long) fi * VsWorldFromShipLightStorage.SECTION_SIZE_INTS;
                            final int level;
                            if (plane.equals("coverage")) {
                                level = readInt(flood.sectionsBufferId(),
                                    base + VsWorldFromShipLightStorage.COVERAGE_START_BYTES / 4 + (bit >> 3)) >>> ((bit & 7) * 4) & 15;
                            } else {
                                final int start = plane.equals("sky") ? VsWorldFromShipLightStorage.SKY_DEFICIT_START_BYTES / 4
                                    : plane.equals("block") ? VsWorldFromShipLightStorage.DEFICIT_START_BYTES / 4 : 183;
                                level = Math.round((readInt(flood.sectionsBufferId(), base + start + (bit >> 2))
                                    >>> ((bit & 3) * 8) & 0xFF) / 16f);
                            }
                            row.append(level == 0 ? '.' : Character.forDigit(Math.min(level, 15), 16));
                        }
                    }
                    LOGGER.info("[autotest] flood_dump y={} z={} x={}..{} |{}|", y, z, cx - r, cx + r, row);
                }
            }
        }
    }

    /** Logs the client's blocks in [x0,x1]x[y0,y1]x[z0,z1], one line per (y, z) row: '.' air, else a letter per id. */
    private static void dumpBlocks(final Minecraft minecraft, final int x0, final int y0, final int z0, final int x1,
        final int y1, final int z1) {
        final java.util.Map<String, Character> legend = new java.util.LinkedHashMap<>();
        for (int y = y1; y >= y0; y--) {
            for (int z = z0; z <= z1; z++) {
                final StringBuilder row = new StringBuilder();
                for (int x = x0; x <= x1; x++) {
                    final var state = minecraft.level.getBlockState(new BlockPos(x, y, z));
                    if (state.isAir()) {
                        row.append('.');
                        continue;
                    }
                    final String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    row.append(legend.computeIfAbsent(id, k -> (char) ('A' + legend.size())));
                }
                LOGGER.info("[autotest] dump_blocks y={} z={} x={}..{} |{}|", y, z, x0, x1, row);
            }
        }
        LOGGER.info("[autotest] dump_blocks legend {}", legend);
    }

    /** Turns the non-air world blocks of a box into one ship, as the ship creator does. */
    private static void shipifyBox(final Minecraft minecraft, final int x0, final int y0, final int z0, final int x1,
        final int y1, final int z1) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("shipify: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        if (!level.getBlockState(new BlockPos(x, y, z)).isAir()) blocks.add(x, y, z);
                    }
                }
            }
            timedAssembly("shipify", () -> ShipAssemblyKt.createNewShipWithBlocks(
                new BlockPos((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2), blocks, level));
        });
    }

    /** All positions of a box. Not held one by one: millions of them slow the assembly that is to be timed down to half. */
    private static final class Box extends java.util.AbstractSet<BlockPos> {
        private final int x0, y0, z0, x1, y1, z1;

        Box(final int x0, final int y0, final int z0, final int x1, final int y1, final int z1) {
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            this.x1 = x1;
            this.y1 = y1;
            this.z1 = z1;
        }

        @Override
        public int size() {
            return Math.multiplyExact(Math.multiplyExact(x1 - x0 + 1, y1 - y0 + 1), z1 - z0 + 1);
        }

        @Override
        public boolean contains(final Object other) {
            return other instanceof final BlockPos pos && pos.getX() >= x0 && pos.getX() <= x1 && pos.getY() >= y0
                && pos.getY() <= y1 && pos.getZ() >= z0 && pos.getZ() <= z1;
        }

        @Override
        public java.util.Iterator<BlockPos> iterator() {
            final java.util.Iterator<BlockPos> all = BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1).iterator();
            return new java.util.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return all.hasNext();
                }

                @Override
                public BlockPos next() {
                    return all.next().immutable();
                }
            };
        }
    }

    /** By name, as it is not on every branch these tests are for. */
    private static void bulkFrom(final int blocks) {
        try {
            Class.forName("org.valkyrienskies.mod.common.assembly.BuriedBlocks").getField("bulkFrom").setInt(null, blocks);
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException("bulk_from: this build does not move blocks in bulk (branch assembly-collision)", e);
        }
    }

    private static void assembleBox(final Minecraft minecraft, final int x0, final int y0, final int z0, final int x1,
        final int y1, final int z1) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("assemble: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            // Collected as by the area assembler, which is part of how long it takes
            timedAssembly("assemble", () -> org.valkyrienskies.mod.common.assembly.ShipAssembler.assembleToShip(level,
                new Box(x0, y0, z0, x1, y1, z1), 1.0, true));
        });
    }

    private static net.minecraft.world.level.levelgen.structure.BoundingBox boxOf(final String[] inst, final int from) {
        return new net.minecraft.world.level.levelgen.structure.BoundingBox(Integer.parseInt(inst[from]),
            Integer.parseInt(inst[from + 1]), Integer.parseInt(inst[from + 2]), Integer.parseInt(inst[from + 3]),
            Integer.parseInt(inst[from + 4]), Integer.parseInt(inst[from + 5]));
    }

    private static Iterable<BlockPos> positions(final net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        return BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    private static void fuzzBlocks(final Minecraft minecraft, final long seed, final int percentOdd,
        final net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        // Blocks that go off by themselves would make two runs differ whatever the assembly does
        final List<Block> odd = BuiltInRegistries.BLOCK.stream()
            .filter(b -> BuiltInRegistries.BLOCK.getKey(b).getNamespace().equals("minecraft"))
            .filter(b -> !b.defaultBlockState().isAir())
            .filter(b -> !BuiltInRegistries.BLOCK.getKey(b).getPath().matches(
                ".*(tnt|fire|lava|command_block|spawner|portal|gateway|sculk|structure|jigsaw|dragon_egg|observer|moving_piston).*"))
            .toList();
        final Block[] plain = {Blocks.STONE, Blocks.END_STONE, Blocks.DIRT, Blocks.OAK_PLANKS, Blocks.IRON_BLOCK};
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final java.util.Random random = new java.util.Random(seed);
            for (final BlockPos pos : positions(box)) {
                final int roll = random.nextInt(100);
                final var states = (roll < percentOdd ? odd.get(random.nextInt(odd.size()))
                    : plain[random.nextInt(plain.length)]).getStateDefinition().getPossibleStates();
                level.setBlock(pos, states.get(random.nextInt(states.size())), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                if (level.getBlockEntity(pos) instanceof final net.minecraft.world.Container container
                    && container.getContainerSize() > 0) {
                    container.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND,
                        1 + random.nextInt(60)));
                }
            }
        });
    }

    private static void assembleSome(final Minecraft minecraft, final String name, final long seed, final int percent,
        final net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final java.util.Random random = new java.util.Random(seed);
            final java.util.Set<BlockPos> blocks = new java.util.HashSet<>();
            for (final BlockPos pos : positions(box)) {
                if (random.nextInt(100) < percent) blocks.add(pos.immutable());
            }
            dumpState(level, name + "-before", box.inflatedBy(4), false);
            timedAssembly("assemble", () ->
                org.valkyrienskies.mod.common.assembly.ShipAssembler.assembleToShip(level, blocks, 1.0, true));
            dumpState(level, name + "-after", box.inflatedBy(4), false);
        });
    }

    private static void dumpState(final ServerLevel level, final String name,
        final net.minecraft.world.level.levelgen.structure.BoundingBox box, final boolean light) {
        try (java.io.PrintWriter out = new java.io.PrintWriter(Files.newBufferedWriter(Path.of("autotest-state-" + name + ".txt")))) {
            dumpBox(level, "world", box, light, out);
            for (int i = 0; i < SHIPIFIED.size(); i++) {
                final ServerShip ship = SHIPIFIED.get(i).ship();
                final var inertia = ship.getInertiaData();
                final var aabb = ship.getShipAABB();
                out.printf(Locale.ROOT, "ship%d mass %.3f com %.6f %.6f %.6f tensor %.6e %.6e %.6e box %s chunks %d%n", i, inertia.getMass(),
                    inertia.getCenterOfMass().x(), inertia.getCenterOfMass().y(), inertia.getCenterOfMass().z(),
                    inertia.getInertiaTensor().m00(), inertia.getInertiaTensor().m11(), inertia.getInertiaTensor().m01(), aabb,
                    ship.getActiveChunksSet().getSize());
                if (aabb != null) {
                    dumpBox(level, "ship" + i, new net.minecraft.world.level.levelgen.structure.BoundingBox(aabb.minX() - 2, aabb.minY() - 2,
                        aabb.minZ() - 2, aabb.maxX() + 1, aabb.maxY() + 1, aabb.maxZ() + 1), light, out);
                }
            }
        } catch (final IOException e) {
            throw new IllegalStateException(name, e);
        }
        LOGGER.info("[autotest] dump_state {} written", name);
    }

    private static void clientSame(final Minecraft minecraft, final net.minecraft.world.level.levelgen.structure.BoundingBox box) {
        final ClientLevel client = minecraft.level;
        final ServerLevel server = minecraft.getSingleplayerServer().getLevel(client.dimension());
        minecraft.getSingleplayerServer().executeBlocking(() -> {
            int blocks = 0;
            int heights = 0;
            int sky = 0;
            int block = 0;
            int solid = 0;
            int brightest = 0;
            for (final BlockPos pos : positions(box)) {
                if (!client.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
                if (!server.getBlockState(pos).isAir()) solid++;
                if (client.getBlockState(pos) != server.getBlockState(pos)) blocks++;
                if (client.getBrightness(LightLayer.SKY, pos) != server.getBrightness(LightLayer.SKY, pos)) sky++;
                final int clientLight = client.getBrightness(LightLayer.BLOCK, pos);
                final int serverLight = server.getBrightness(LightLayer.BLOCK, pos);
                if (clientLight != serverLight) {
                    block++;
                    if (Math.max(clientLight, serverLight) > brightest) {
                        brightest = Math.max(clientLight, serverLight);
                        LOGGER.info("[autotest] client_same: block light at {} is {} for the client, {} for the server, {} there",
                            pos.toShortString(), clientLight, serverLight, server.getBlockState(pos));
                    }
                }
            }
            for (int x = box.minX(); x <= box.maxX(); x++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    if (!client.getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
                    for (final var type : List.of(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                        net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE)) {
                        if (client.getHeight(type, x, z) != server.getHeight(type, x, z)) heights++;
                    }
                }
            }
            LOGGER.info("[autotest] client_same {}: {} blocks left there, different: {} blocks, {} heights, {} sky light, {} block light",
                box, solid, blocks, heights, sky, block);
        });
    }

    /** The pending ticks of a box in the order they will run in, which decides which water flows first, for example. */
    private static void dumpTicks(final ServerLevel level, final String of,
        final net.minecraft.world.level.levelgen.structure.BoundingBox box, final java.io.PrintWriter out) {
        final List<net.minecraft.world.ticks.ScheduledTick<?>> ticks = new ArrayList<>();
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                final var chunk = level.getChunk(x, z);
                ((net.minecraft.world.ticks.LevelChunkTicks<?>) chunk.getBlockTicks()).getAll().forEach(ticks::add);
                ((net.minecraft.world.ticks.LevelChunkTicks<?>) chunk.getFluidTicks()).getAll().forEach(ticks::add);
            }
        }
        ticks.removeIf(tick -> !box.isInside(tick.pos()));
        ticks.sort(java.util.Comparator.<net.minecraft.world.ticks.ScheduledTick<?>>comparingLong(tick -> tick.triggerTick())
            .thenComparing(tick -> tick.priority()).thenComparingLong(tick -> tick.subTickOrder()));
        final long now = level.getGameTime();
        for (int i = 0; i < ticks.size(); i++) {
            final var tick = ticks.get(i);
            out.println(of + " order " + i + " in " + (tick.triggerTick() - now) + ' ' + tick.type() + " at " + tick.pos().toShortString());
        }
    }

    private static void dumpBox(final ServerLevel level, final String of,
        final net.minecraft.world.level.levelgen.structure.BoundingBox box, final boolean light, final java.io.PrintWriter out) {
        for (final BlockPos pos : positions(box)) {
            final var state = level.getBlockState(pos);
            final var blockEntity = level.getBlockEntity(pos);
            final StringBuilder line = new StringBuilder(of).append(' ').append(pos.toShortString()).append(' ').append(state);
            if (blockEntity != null) line.append(' ').append(blockEntity.saveWithFullMetadata());
            if (level.getBlockTicks().hasScheduledTick(pos, state.getBlock())) line.append(" tick");
            if (level.getFluidTicks().hasScheduledTick(pos, state.getFluidState().getType())) line.append(" fluidtick");
            level.getPoiManager().getType(pos).ifPresent(poi -> line.append(" poi ").append(poi.unwrapKey()));
            if (light) {
                line.append(" sky ").append(level.getBrightness(LightLayer.SKY, pos))
                    .append(" block ").append(level.getBrightness(LightLayer.BLOCK, pos));
            } else if (state.isAir() && blockEntity == null) {
                continue;
            }
            out.println(line);
        }
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                out.println(of + " heights " + x + ' ' + z + ' '
                    + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z) + ' '
                    + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z));
            }
        }
        dumpTicks(level, of, box, out);
        // What was dropped, without where it bounced to
        final java.util.Map<String, Integer> entities = new java.util.TreeMap<>();
        for (final var entity : level.getEntities((net.minecraft.world.entity.Entity) null,
            net.minecraft.world.phys.AABB.of(box).inflate(3.0), e -> !(e instanceof net.minecraft.world.entity.player.Player))) {
            final String what = entity instanceof final net.minecraft.world.entity.item.ItemEntity item
                ? item.getItem().getItem().toString() : entity.getType().toString();
            entities.merge(what, entity instanceof final net.minecraft.world.entity.item.ItemEntity item
                ? item.getItem().getCount() : 1, Integer::sum);
        }
        entities.forEach((what, count) -> out.println(of + " entity " + what + " x" + count));
    }

    private static void scaleShips(final Minecraft minecraft, final int first, final int last, final double scale,
        final double x, final double y, final double z, final double spacing) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        final ServerLevel level = server.getLevel(minecraft.level.dimension());
        final int side = (int) Math.ceil(Math.sqrt(last - first + 1));
        server.execute(() -> {
            final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
            final var world = (org.valkyrienskies.core.api.world.ServerShipWorld)
                org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
            for (int i = first; i <= last; i++) {
                final ServerShip ship = SHIPIFIED.get(i).ship();
                core.scaleShip(world, ship, scale);
                final var box = ship.getShipAABB();
                final double aboveBottom = (ship.getInertiaData().getCenterOfMass().y() - box.minY()) * scale;
                core.teleportShip(world, ship, core.newShipTeleportData(
                    new org.joml.Vector3d(x + ((i - first) % side - (side - 1) / 2.0) * spacing, y + aboveBottom,
                        z + ((i - first) / side - (side - 1) / 2.0) * spacing),
                    new org.joml.Quaterniond(), new org.joml.Vector3d(), new org.joml.Vector3d(),
                    org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(level), scale, null));
                ship.setStatic(true);
            }
            LOGGER.info("[autotest] scale_ships {}..{} to {}", first, last, scale);
        });
    }

    /** Times whole ticks, as what entities do near ships is no part of drawing a frame. */
    private static final class TickCost {
        private static final int WARMUP = 20;
        private static volatile String label;
        private static int left;
        private static long serverStart;
        private static long clientStart;
        private static final List<Double> server = java.util.Collections.synchronizedList(new ArrayList<>());
        private static final List<Double> client = new ArrayList<>();
        private static jdk.jfr.Recording recording;

        static void start(final String name, final int ticks) {
            server.clear();
            client.clear();
            left = ticks + WARMUP;
            try {
                recording = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"));
                recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(10));
                recording.start();
            } catch (final IOException | java.text.ParseException e) {
                throw new IllegalStateException("tick_cost", e);
            }
            label = name;
        }

        static boolean running() {
            return label != null;
        }

        static void onServerTick(final TickEvent.ServerTickEvent event) {
            if (label == null) return;
            if (event.phase == TickEvent.Phase.START) serverStart = System.nanoTime();
            else if (serverStart != 0) server.add((System.nanoTime() - serverStart) / 1e6);
        }

        static void onClientTick(final TickEvent.ClientTickEvent event) {
            if (label == null) return;
            if (event.phase == TickEvent.Phase.START) {
                clientStart = System.nanoTime();
                return;
            }
            if (clientStart == 0) return;
            client.add((System.nanoTime() - clientStart) / 1e6);
            if (--left > 0) return;
            LOGGER.info("[autotest] tick_cost {}: client {} server {} fps {}", label, summary(client),
                summary(List.copyOf(server)), Minecraft.getInstance().getFps());
            try {
                recording.stop();
                recording.dump(Path.of("autotest-tick-" + label + ".jfr"));
                recording.close();
            } catch (final IOException e) {
                throw new IllegalStateException("tick_cost", e);
            }
            clientStart = 0;
            serverStart = 0;
            label = null;
        }

        private static String summary(final List<Double> times) {
            final double[] sorted = times.stream().skip(WARMUP).mapToDouble(Double::doubleValue).sorted().toArray();
            if (sorted.length == 0) return "none";
            return String.format(Locale.ROOT, "%.2f ms (worst %.1f, %d ticks)", sorted[sorted.length / 2], sorted[sorted.length - 1],
                sorted.length);
        }
    }

    /** Says when the server or the client stood still, once an assembly has begun. */
    private static final class Stalls {
        private static final long WORTH_A_LINE = 150_000_000L;
        private static volatile boolean on;
        private static long server;
        private static long client;

        static void onServerTick(final TickEvent.ServerTickEvent event) {
            if (event.phase == TickEvent.Phase.END) server = since("server", server);
        }

        static void onClientTick(final TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) client = since("client", client);
        }

        private static long since(final String side, final long last) {
            final long now = System.nanoTime();
            if (on && last != 0 && now - last > WORTH_A_LINE) {
                LOGGER.info("[autotest] {} stood still for {} ms", side, (now - last) / 1_000_000L);
            }
            return now;
        }
    }

    private static jdk.jfr.Recording afterwards;

    /** Ends the recording of what followed the last assembly, to autotest-after.jfr. */
    private static void stopRecording() {
        try {
            afterwards.stop();
            afterwards.dump(Path.of("autotest-after.jfr"));
            afterwards.close();
            afterwards = null;
        } catch (final IOException e) {
            throw new IllegalStateException("stop_recording", e);
        }
    }

    /** Says how long the server is held up by an assembly, and records what it does, to autotest-<name>.jfr. */
    private static void timedAssembly(final String name, final java.util.function.Supplier<ServerShip> assembly) {
        try (jdk.jfr.Recording recording = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"))) {
            recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(10));
            recording.start();
            Stalls.on = true;
            final long start = System.nanoTime();
            final ServerShip ship = assembly.get();
            LOGGER.info("[autotest] {} took {} ms: ship {}", name, (System.nanoTime() - start) / 1_000_000L, ship.getId());
            recording.stop();
            recording.dump(Path.of("autotest-" + name + ".jfr"));
            if (afterwards != null) afterwards.close();
            afterwards = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"));
            afterwards.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(10));
            afterwards.start();
            ship.setStatic(true);
            SHIPIFIED.add(new Shipified(ship, new org.joml.Vector3d(ship.getTransform().getPositionInWorld())));
        } catch (final IOException | java.text.ParseException e) {
            throw new IllegalStateException(name, e);
        }
    }

    private record Shipified(ServerShip ship, org.joml.Vector3dc spawnPos) {
    }

    private static final java.util.List<Shipified> SHIPIFIED = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Makes the {@code index}-th shipified ship (from 0) the one that rotate_ship, move_ship and the like act on. */
    private static void useShipified(final int index) {
        final Shipified chosen = SHIPIFIED.get(index);
        lightShip = chosen.ship();
        lightShipSpawnPos = chosen.spawnPos();
        LOGGER.info("[autotest] use_shipified {}: id={} at {} rotation {}", index, lightShip.getId(),
            lightShip.getTransform().getPositionInWorld(), lightShip.getTransform().getShipToWorldRotation());
    }

    private static int readInt(final int buffer, final long intIndex) {
        final int[] out = new int[1];
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER, buffer);
        org.lwjgl.opengl.GL15.glGetBufferSubData(org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER, intIndex * 4, out);
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER, 0);
        return out[0];
    }

    private static void lightProbe(final Minecraft minecraft) {
        if (lightShip == null || lightShipCentre == null) {
            LOGGER.info("[autotest] light_probe: no ship");
            return;
        }
        final ClientLevel level = minecraft.level;
        final BlockPos c = lightShipCentre;
        LOGGER.info("[autotest] light_probe: client BLOCK light around shipyard emitter {}", c);
        for (int dy = 2; dy >= -2; dy--) {
            final StringBuilder row = new StringBuilder();
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    final BlockPos p = c.offset(dx, dy, dz);
                    row.append(String.format("%2d", level.getBrightness(LightLayer.BLOCK, p)));
                    row.append(level.getBlockState(p).isAir() ? "." : "#");
                }
                row.append(" | ");
            }
            LOGGER.info("[autotest] light_probe: dy={} {}", dy, row);
        }
    }

    /**
     * Move the ship by a fixed delta every tick, keeping it static -- i.e. dragging it, the way a
     * player does.
     *
     * <p>This exists because {@code drift_ship}, which hands the ship a velocity and lets physics carry
     * it, does not stay in motion: the ship is no longer static, so it falls the few blocks to the
     * ground and stops within about six ticks. Every flicker measurement taken with it was therefore of
     * a ship sitting still -- the lit pool was byte-identical across frames 14 to 24 while the numbers
     * suggested motion. A position-controlled drag keeps moving for as long as the script says.
     */
    private static void applyDrag(final Minecraft minecraft) {
        final org.joml.Vector3dc delta = dragDelta;
        if (delta == null || lightShip == null || minecraft.level == null) {
            return;
        }
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            try {
                final ServerLevel serverLevel = server.getLevel(dimension);
                final String dimensionId = org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(serverLevel);
                final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
                final org.valkyrienskies.core.api.world.ServerShipWorld shipWorld =
                    (org.valkyrienskies.core.api.world.ServerShipWorld)
                        org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
                final org.joml.Vector3d target =
                    new org.joml.Vector3d(lightShip.getTransform().getPositionInWorld()).add(delta);
                final org.joml.Quaterniond turned = new org.joml.Quaterniond(lightShip.getTransform().getShipToWorldRotation());
                if (dragSpin != null) turned.premul(dragSpin);
                core.teleportShip(shipWorld, lightShip, core.newShipTeleportData(
                    target, turned,
                    new org.joml.Vector3d(), new org.joml.Vector3d(), dimensionId, null, null));
            } catch (final Throwable t) {
                LOGGER.error("[autotest] drag_ship FAILED -- the ship is NOT moving", t);
                dragDelta = null;
            }
        });
    }

    /**
     * A solid stone block with a one-wide HORIZONTAL shaft bored through it, an emitter sealed at the
     * inner end, and the shaft opening on one side face.
     *
     * <p>Sized so light arrives at the mouth with strength {@code 14 - shaftLen}: at 14 it reaches open
     * air with exactly nothing left. Anything visible outside the hull in that case is light the
     * propagation says does not exist.
     *
     * <p>Horizontal and viewed from above on purpose. A vertical shaft photographed from overhead just
     * looks down the bore at the glowstone, which says nothing about what escapes; with the shaft
     * horizontal, an overhead shot sees the hull's top face and the ground around it -- the surfaces
     * that must stay black -- while the mouth is edge-on.
     */
    private static void spawnShaftShip(final Minecraft minecraft, final int x, final int y, final int z,
        final int shaftLen, final Block emitter) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("light_shaft: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int dx = 0; dx <= shaftLen + 2; dx++) {
                for (int dy = 0; dy <= 4; dy++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        final BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
                        // The emitter sits at dx=1 with a stone wall at dx=0 in front of it, so it is
                        // enclosed on every side except the shaft. Putting it at dx=0 -- on the box's
                        // own outer face -- leaves it exposed to open air, and its light then walks
                        // straight out of the hull without ever entering the shaft: every shaft length
                        // reported the same ~250 exit cells at strength 14 and the same glow at the
                        // emitter end, which is a broken fixture, not a broken flood.
                        final boolean source = dx == 1 && dy == 2 && dz == 0;
                        final boolean shaft = dx > 1 && dy == 2 && dz == 0;
                        if (shaft) {
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                        } else {
                            level.setBlock(pos,
                                (source ? emitter : Blocks.STONE).defaultBlockState(), 3);
                        }
                        blocks.add(pos.getX(), pos.getY(), pos.getZ());
                    }
                }
            }
            final ServerShip ship =
                ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            lightShip = ship;
            lightShipEmitter = emitter;
            lightShipSpawnPos = new org.joml.Vector3d(ship.getTransform().getPositionInWorld());
            lightShipCentre = null;
            final org.joml.primitives.AABBic aabb = ship.getShipAABB();
            if (aabb != null) {
                outer:
                for (int sx = aabb.minX(); sx < aabb.maxX(); sx++) {
                    for (int sy = aabb.minY(); sy < aabb.maxY(); sy++) {
                        for (int sz = aabb.minZ(); sz < aabb.maxZ(); sz++) {
                            final BlockPos pp = new BlockPos(sx, sy, sz);
                            if (level.getBlockState(pp).is(emitter)) {
                                lightShipCentre = pp;
                                break outer;
                            }
                        }
                    }
                }
            }
            LOGGER.info("[autotest] light_shaft id={} at ({} {} {}) horizontal shaftLen={} -> light "
                + "reaches the mouth at strength {}; emitter at shipyard {}", ship.getId(), x, y, z,
                shaftLen, Math.max(0, 14 - shaftLen), lightShipCentre);
        });
    }

    /**
     * Swap the ship's emitter block for stone and back.
     *
     * <p>Overhead shots of a ship sitting in a superflat world are dominated by moonlight on its top
     * face -- bright enough (max 252 at midnight) to bury anything the ship itself contributes. A pair
     * of shots differing only in whether the emitter exists cancels all of that, leaving exactly the
     * ship's own light.
     */
    private static void setEmitter(final Minecraft minecraft, final boolean on) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || lightShipCentre == null) {
            throw new IllegalStateException("emitter: no ship with a known emitter");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        final Block emitter = lightShipEmitter;
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final Block before = level.getBlockState(lightShipCentre).getBlock();
            level.setBlock(lightShipCentre,
                (on ? emitter : Blocks.STONE).defaultBlockState(), 3);
            final Block after = level.getBlockState(lightShipCentre).getBlock();
            LOGGER.info("[autotest] emitter {} at shipyard {}: {} -> {}{}", on ? "ON" : "OFF",
                lightShipCentre, before, after,
                before == after ? "  *** NO-OP ***" : "");
        });
    }

    /**
     * A flat unlit stone plate assembled as its OWN ship — the receiver for ship-to-ship lighting.
     *
     * <p>It has to be a separate ship, not more blocks on the lit one: light reaching a ship's own
     * blocks goes through the self-lighting path, and what is under test here is the ship-on-ship path,
     * which only runs for light arriving from elsewhere. Deliberately holds no emitter, so anything
     * that lights it came from another ship.
     */
    private static void spawnPlateShip(final Minecraft minecraft, final int x, final int y, final int z,
        final int halfSize, final double yawDeg, final double fracOffset) {
        final MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("plate_ship: no integrated server");
        }
        final ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            final ServerLevel level = server.getLevel(dimension);
            final DenseBlockPosSet blocks = new DenseBlockPosSet();
            for (int dx = -halfSize; dx <= halfSize; dx++) {
                for (int dz = -halfSize; dz <= halfSize; dz++) {
                    final BlockPos pos = new BlockPos(x + dx, y, z + dz);
                    level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
                    blocks.add(pos.getX(), pos.getY(), pos.getZ());
                }
            }
            final ServerShip ship =
                ShipAssemblyKt.createNewShipWithBlocks(new BlockPos(x, y, z), blocks, level);
            ship.setStatic(true);
            // Optionally taken OFF the block lattice and turned, because a receiver sitting exactly on
            // integer coordinates hides every quantisation effect the grid can produce -- which is the
            // condition worth testing, not the tidy one.
            if (yawDeg != 0.0 || fracOffset != 0.0) {
                try {
                    final String dimensionId =
                        org.valkyrienskies.mod.common.VSGameUtilsKt.getDimensionId(level);
                    final var core = org.valkyrienskies.mod.common.VSGameUtilsKt.getVsCore();
                    final org.valkyrienskies.core.api.world.ServerShipWorld shipWorld =
                        (org.valkyrienskies.core.api.world.ServerShipWorld)
                            org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(server);
                    final org.joml.Vector3d target =
                        new org.joml.Vector3d(ship.getTransform().getPositionInWorld())
                            .add(fracOffset, fracOffset * 0.5, fracOffset * 0.75);
                    core.teleportShip(shipWorld, ship, core.newShipTeleportData(target,
                        new org.joml.Quaterniond().rotateY(java.lang.Math.toRadians(yawDeg)),
                        new org.joml.Vector3d(), new org.joml.Vector3d(), dimensionId, null, null));
                } catch (final Throwable t) {
                    LOGGER.error("[autotest] plate_ship offset FAILED -- receiver is still lattice "
                        + "aligned", t);
                }
            }
            LOGGER.info("[autotest] plate_ship id={} at ({} {} {}) half={} yaw={} frac={} "
                + "(receiver, no emitter)", ship.getId(), x, y, z, halfSize, yawDeg, fracOffset);
        });
    }

    private static void logShipLightInfo(final Minecraft minecraft) {
        if (lightShip == null) {
            LOGGER.info("[autotest] ship_light_info: no ship");
            return;
        }
        LOGGER.info("[autotest] ship_light_info: id={} shipyardCentre={} posInWorld={} aabb={} serverRot={}",
            lightShip.getId(), lightShipCentre, lightShip.getTransform().getPositionInWorld(),
            lightShip.getWorldAABB(), lightShip.getTransform().getShipToWorldRotation());
        // The light flood reads the CLIENT ship's RENDER transform, so that is the only rotation that
        // can explain what a screenshot shows. A server ship that turned while the client copy had not
        // yet been told would look exactly like a shader that fails under rotation.
        if (minecraft.level == null) {
            return;
        }
        for (final org.valkyrienskies.core.api.ships.ClientShip ship
            : org.valkyrienskies.mod.common.VSGameUtilsKt.getShipObjectWorld(minecraft.level).getLoadedShips()) {
            if (ship.getId() != lightShip.getId()) {
                continue;
            }
            LOGGER.info("[autotest] ship_light_info: clientRot={} renderRot={} renderAabb={}",
                ship.getTransform().getShipToWorldRotation(),
                ship.getRenderTransform().getShipToWorldRotation(), ship.getRenderAABB());
        }
    }

    /**
     * Open an EXISTING save by its directory name, rather than generating a fresh flat world.
     *
     * <p>For reproducing something reported in a real world: the ships, their positions and their
     * shapes are the report, and a synthetic 3x3x3 box cannot stand in for them.
     */
    private void loadWorld(final Minecraft minecraft, final String dirName) {
        LOGGER.info("[autotest] loading existing save '{}'", dirName);
        minecraft.createWorldOpenFlows().loadLevel(minecraft.screen, dirName);
        this.waitingForLevel = true;
        this.waitedForLevel = 0;
    }

    private void createWorld(final Minecraft minecraft, final String name) {
        // createFreshLevel reuses a save folder of the same name, and VS's ship data in it survives: every rerun of a
        // scene stacked another ship onto the last run's, which then all shaded the world at once. Start clean.
        final Path save = minecraft.getLevelSource().getBaseDir().resolve(name);
        if (Files.isDirectory(save)) {
            try (var walk = Files.walk(save)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.delete(path);
                    } catch (final IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            } catch (final IOException e) {
                throw new IllegalStateException("world: could not clear the old save " + save, e);
            }
        }
        final LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
            new GameRules(), WorldDataConfiguration.DEFAULT);
        final WorldOptions options = new WorldOptions(0L, false, false);
        minecraft.createWorldOpenFlows().createFreshLevel(name, settings, options,
            access -> access.registryOrThrow(Registries.WORLD_PRESET)
                .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        this.waitingForLevel = true;
        this.waitedForLevel = 0;
    }

    private static void screenshot(final Minecraft minecraft, final String name) {
        Screenshot.grab(minecraft.gameDirectory, name + ".png", minecraft.getMainRenderTarget(),
            component -> LOGGER.info("[autotest] screenshot {}: {}", name, component.getString()));
    }

    private void finish(final Minecraft minecraft, final String result) {
        if (this.done) {
            return;
        }
        this.done = true;
        LOGGER.info("[autotest] gl errors: {}", glErrors);
        LOGGER.info("[autotest] finished: {}", result);
        if (!result.startsWith("OK")) {
            screenshot(minecraft, "error");
        }
        try {
            Files.writeString(minecraft.gameDirectory.toPath().resolve("autotest-result.txt"), result + "\n");
        } catch (final IOException e) {
            LOGGER.error("[autotest] could not write result file", e);
        }
        minecraft.execute(minecraft::stop);
        forceExitAfterGracePeriod();
    }

    /**
     * Minecraft's own exit regularly never completes here: {@code Minecraft#stop()} calls {@code System.exit}, the
     * VM starts its exit sequence and then blocks forever on a thread — usually in the GL driver — that never
     * reaches a safepoint. Nothing is logged from the watchdog on purpose: Forge routes stdout through log4j, and
     * a wedged shutdown is exactly the state where writing to it blocks too.
     */
    private static void forceExitAfterGracePeriod() {
        final Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(EXIT_GRACE_MILLIS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            Runtime.getRuntime().halt(0);
        }, "vs-autotest-exit-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private static String join(final String[] parts, final int from) {
        return String.join(" ", java.util.Arrays.copyOfRange(parts, from, parts.length));
    }

    /**
     * Saves every live GL program's binary to run/autotest_programs/ and logs, per program, the driver's own
     * accounting where it carries one: NVIDIA's binaries embed the compiled assembly as text, with the temporary
     * registers and the local-memory array ("TEMP lmem0[n]") each stage declares.
     */
    private static void dumpPrograms(final Minecraft minecraft) {
        final Path dir = minecraft.gameDirectory.toPath().resolve("autotest_programs");
        try {
            Files.createDirectories(dir);
            for (int id = 1; id < 4096; id++) {
                if (!org.lwjgl.opengl.GL20.glIsProgram(id)) continue;
                final int len = org.lwjgl.opengl.GL20.glGetProgrami(id, org.lwjgl.opengl.GL41.GL_PROGRAM_BINARY_LENGTH);
                if (len <= 0) continue;
                final java.nio.ByteBuffer buf = org.lwjgl.system.MemoryUtil.memAlloc(len);
                try {
                    final int[] fmt = new int[1];
                    org.lwjgl.opengl.GL41.glGetProgramBinary(id, null, fmt, buf);
                    final byte[] bytes = new byte[buf.remaining()];
                    buf.get(bytes);
                    Files.write(dir.resolve("program_" + id + ".bin"), bytes);
                    final String text = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
                    final StringBuilder info = new StringBuilder();
                    final java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(!!NV[a-z]+[0-9.]+)|TEMP (lmem[0-9]+\\[[0-9]+\\])").matcher(text);
                    while (m.find()) info.append(' ').append(m.group(1) != null ? m.group(1) : m.group(2));
                    final int uniforms = org.lwjgl.opengl.GL20.glGetProgrami(id, org.lwjgl.opengl.GL20.GL_ACTIVE_UNIFORMS);
                    final StringBuilder vs = new StringBuilder();
                    for (int u = 0; u < uniforms; u++) {
                        final String name = org.lwjgl.opengl.GL31.glGetActiveUniformName(id, u);
                        if (name.startsWith("u_Vs")) vs.append(' ').append(name);
                    }
                    LOGGER.info("[autotest] program {}: {} bytes;{} | uniforms:{}", id, len, info, vs);
                } finally {
                    org.lwjgl.system.MemoryUtil.memFree(buf);
                }
            }
        } catch (final IOException e) {
            throw new RuntimeException("dump_programs failed", e);
        }
    }

}
