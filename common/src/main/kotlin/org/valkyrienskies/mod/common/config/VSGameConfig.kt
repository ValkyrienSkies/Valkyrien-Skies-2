package org.valkyrienskies.mod.common.config

import org.valkyrienskies.core.internal.config.ConfigCategory
import org.valkyrienskies.core.internal.config.ConfigEntry
import org.valkyrienskies.mod.mixinducks.feature.mass_tooltip.MassTooltipVisibility

object VSGameConfig {

    @JvmField
    val CLIENT = Client()

    @JvmField
    val SERVER = Server()

    @JvmField
    val COMMON = Common()

    class Client {
        @ConfigCategory(title = "Tooltips")
        val Tooltip = TOOLTIP()

        @ConfigCategory(title = "Block Tint")
        val BlockTinting = BLOCKTINT()

        @ConfigCategory(title = "SoundEffect")
        val SoundEffect = SOUNDEFFECT()
        
        @ConfigCategory(title = "Connectivity")
        val Connectivity = CONNECTIVITY()

        @ConfigCategory(title = "Performance")
        val Performance = PERFORMANCE()

        @ConfigEntry(description = "Draw ships directly from the server's physics snapshots for smoother motion. Turn this off to use the older tick interpolation.")
        var directFromPhysicsRendering = true

        @ConfigCategory(title = "Distant ships")
        val DistantShips = DISTANT_SHIPS()

        @ConfigEntry(description = "Renders the VS2 debug HUD with TPS")
        var renderDebugText = false

        @ConfigEntry(description = "Render synchronized retained flood fluid inside ships")
        var renderFloodedVoxels = true

        @ConfigEntry(description = "Use synchronized retained flood fluid for camera fog and fluid overlays")
        var renderFloodedFluidFog = true

        @ConfigEntry(description = "Hide external world fluid surfaces inside synchronized dry ship volumes")
        var renderFluidOcclusion = true

        @ConfigEntry(description = "Grace period before a player's camera is no longer considered to be within a sealed area")
        var sealedAreaCameraGracePeriod = 2

        @ConfigEntry(
            description = "Recommend ship slugs in mc commands where player names could be used ex. /tp ship-name wich could pollute user autocomplete"
        )
        var recommendSlugsInMcCommands = true

        class TOOLTIP {
            @ConfigEntry(
                description = "Set when the Mass Tooltip is Visible"
            )
            var massTooltipVisibility = MassTooltipVisibility.ADVANCED

            @ConfigEntry(
                description = "Use Imperial Units to show Mass"
            )
            var useImperialUnits = false
        }

        class BLOCKTINT {
            @ConfigEntry(
                description = "Partly fixes the block tinting issue with blocks on ships"
            )
            var fixBlockTinting = false
        }

        class SOUNDEFFECT {
            @ConfigEntry(description = "Enable doppler effect for sounds")
            var enableDopplerEffect = true

            @ConfigEntry(description = "Doppler effect scaler. 1.0 for realistic; smaller value results in weaker doppler effect")
            var dopplerEffectScale = 1.0 / 20
        }
        class CONNECTIVITY {
            @Deprecated("Legacy dynamic connectivity is disabled.")
            var enableClientConnectivity: Boolean
                get() = false
                set(value) {}
        }

        class PERFORMANCE {
            @ConfigEntry(
                description = "Base per-frame time budget, in milliseconds, for applying deferred ship chunk packets on the client.",
                min = 1.0,
                max = 200.0
            )
            var shipChunkPacketBaseBudgetMs = 5

            @ConfigEntry(
                description = "Per-frame time budget, in milliseconds, for applying deferred ship chunk packets when a small backlog is present.",
                min = 1.0,
                max = 300.0
            )
            var shipChunkPacketBacklogBudgetMs = 20

            @ConfigEntry(
                description = "Per-frame time budget, in milliseconds, for applying deferred ship chunk packets when a large backlog is present.",
                min = 1.0,
                max = 500.0
            )
            var shipChunkPacketLargeBacklogBudgetMs = 80

            @ConfigEntry(
                description = "Maximum number of cached ship chunks to unload per client tick.",
                min = 1.0,
                max = 1024.0
            )
            var shipChunkUnloadBatchSize = 64

            @ConfigEntry(
                description = "Maximum distance (blocks) from the camera at which client particles collide " +
                    "with ships. Particle-vs-ship collision is purely cosmetic and runs per particle every " +
                    "tick (convex-polygon collision), so it gets very expensive around large fleets. Particles " +
                    "beyond this distance skip it (imperceptible). Set to 0 to disable particle-ship collision entirely.",
                min = 0.0,
                max = 256.0
            )
            var maxParticleShipCollisionDistance = 48

            @ConfigEntry(
                description = "How far a moving ship's blocks shelter the particles it carries from the " +
                    "passing air. Set to 0 to disable sheltering.",
                min = 0.0,
                max = 8.0
            )
            var particleShelterReach = 4
        }

        class DISTANT_SHIPS {
            @ConfigEntry(
                description = "Show ships beyond the ship load distance, out to your view distance (the larger of " +
                    "the vanilla render distance and the Distant Horizons LOD distance), or shipRenderDistance when " +
                    "set. The server sends these ships as block snapshots and the batched renderer draws them. They " +
                    "are not loaded, so you cannot interact with them until they are within the ship load distance."
            )
            var renderDistantShips = true

            @ConfigEntry(
                description = "Max ship render distance, in chunks. Can exceed terrain render distance. " +
                    "0 uses your render distance (or Distant Horizons distance) for distant ships; " +
                    "loaded ships follow the server load distance.",
                min = 0.0,
                max = 4096.0
            )
            var shipRenderDistance = 0
        }

        @ConfigEntry(
            description = "The default ship renderer. Changes rebuild client render state. FLYWHEEL draws hulls with the terrain renderer if its 1.x backend is unavailable or shader packs are off and an addon registers a material selector or requests a geometry mask."
        )
        var defaultRenderer = ShipRenderer.BATCHED

        @ConfigEntry(description = "Apply face shading in world coordinates to tilted ships. Applies to vanilla, Sodium/Embeddium, and batched ship rendering.")
        var betterVanillaShipShading = false

        @ConfigEntry(description = "Use biome colors at the ship's world position. Applies to Sodium/Embeddium and batched ships. Disable to use baked shipyard colors and stop biome updates.")
        var dynamicShipBiomeTinting = false

        @ConfigEntry(description = "Sample world block and sky light at the ship's world position. Applies to Sodium/Embeddium, Flywheel, and batched ships. Disable to use baked shipyard light and stop world-light updates.")
        var dynamicShipLighting = false

        @ConfigEntry(description = "Enable light from ships for all renderers. Disable to stop emitter collection, light propagation, and light uploads. Use shipShadows to control visual shadows separately.")
        var dynamicShipToWorldLighting = true

        fun isShipToWorldLightingEnabled(): Boolean =
            dynamicShipToWorldLighting

        @ConfigEntry(description = "Ship AO merging: ships packed close together shade one another as one ship of the same blocks would. Each surface traces up to three nearby ships cheaply; a surface near more ships than that (a crowd, such as a collapsed pile of small ships) has to trace the rest voxel by voxel. EXACT traces them exactly, which can cost several milliseconds per frame in a big pile. FAST traces them at under half that cost, with corners of their lone blocks shading slightly darker than exact. OFF does not trace them: only the three nearest ships shade the surface. Changes rebuild the chunk shaders; under a shader pack, reload the pack.")
        var shipAoMerging = ShipAoMerging.EXACT

        @ConfigEntry(description = "Ship AO is worked out per pixel within this many blocks of the camera. Farther out each vertex works it out at its own position and the face blends between them, the way vanilla's smooth AO works, which costs far less in a crowd of ships. 0 does it per vertex everywhere; a large value per pixel everywhere it reaches.")
        var shipAoPixelDistance = 16.0

        @ConfigEntry(description = "Past this many blocks from the camera, per-vertex ship AO stops merging crowds (see shipAoMerging): each surface is shaded by its three nearest ships only.")
        var shipAoMergeDistance = 48.0

        @ConfigEntry(description = "How ship AO passes from per-pixel to per-vertex at shipAoPixelDistance. DITHER mixes the two pixel by pixel with a pattern that changes every frame, and needs a shader pack with temporal anti-aliasing to smooth it. CROSSFADE switches regions of the world as the camera moves away or closer and fades them over a few frames. AUTO picks DITHER under a shader pack that uses temporal anti-aliasing and CROSSFADE otherwise. Changes rebuild the chunk shaders; under a shader pack, reload the pack.")
        var shipAoLodTransition = ShipAoLodTransition.AUTO

        @ConfigEntry(description = "Draw ship shadows on terrain and other ships with a top-down shadow map. Only used where the GPU light flood cannot carry sky light (shipsBlockWorldLight off, or no OpenGL 4.3): the flood shades what ships cover from the sky the way vanilla's sky light would, and replaces this. Disable this to skip the shadow map pass.")
        var shipShadows = false

        // The batched renderer and VanillaShipMask read this, so it stays even though the vanilla ship path
        // no longer scales its face shade by it.
        @ConfigEntry(description = "Directional shade strength for ship faces when betterVanillaShipShading is on. Without it, ships use the normal Minecraft face shade. 0 gives all faces the same shade. 1 uses the full Minecraft face shade.", min = 0.0, max = 1.0)
        var shipShadeStrength = 0.6

        fun isShipToWorldShaderEnabled(): Boolean =
            isShipToWorldLightingEnabled() || (shipShadows && shipShadowStrength > 0.0)

        @ConfigEntry(description = "Visual ship shadow strength. 0 keeps full ambient sky light. 1 removes all sky light below a ship. This does not change mob spawn light checks.", min = 0.0, max = 1.0)
        var shipShadowStrength = 0.4

        @ConfigEntry(description = "Width of the ship shadow filter, in blocks. Set this to 0 for hard shadows.", min = 0.0, max = 4.0)
        var shipShadowSoftness = 0.35

        @ConfigEntry(description = "Increase shadow filter width per block between the surface and the shadow caster. Zero keeps a fixed width. A softness of zero keeps hard shadows.", min = 0.0, max = 0.5)
        var shipShadowBlurGrowth = 0.08

        @ConfigEntry(description = "Enable searching by block physical properties in JEI")
        var jeiSearch = true

        @ConfigEntry(description = "Prefix character used for searching block properties. Must be a single character!")
        var searchPrefix = "~"

        @ConfigEntry(
            description = "Compute per-ship drag/lift debug info every singleplayer server tick. This data only feeds " +
                "the F3+B ship drag/lift debug renderer, but costs rebuilding two maps " +
                "over every loaded ship each tick. Turn it off if you want to test performance without it running. This setting does not affect servers"
        )
        var computeDragDebugInfo = true
        @ConfigEntry(description = "Flood ship-to-world light on the GPU with compute shaders instead of on the CPU. Runs every frame instead of every 15th, and lets hulls and terrain actually block ship light. Requires OpenGL 4.3; falls back to the CPU flood automatically when unavailable.")
        var gpuDynamicLightFlood = true

        @ConfigEntry(description = "Let ships block world light: a torch boxed in by a ship's hull stops lighting the terrain and ship surfaces outside it, and a ship overhead shades what is under it from the sky. Re-floods world block and sky light around every ship on the GPU each frame. Needs the GPU light flood (gpuDynamicLightFlood) and ship-to-world lighting.")
        var shipsBlockWorldLight = true

        @ConfigEntry(description = "Debug paint for the GPU light flood, replacing world terrain shading. 0 = off. 1 = leak hunt: GREEN is light the flood justifies, RED is light applied beyond it, BLUE is a fragment outside the tracked grid. 2 = accuracy: RED is vanilla's own block light, GREEN is the flood, so agreement reads yellow. 3 = ship chunks: RED is the shipyard-baked lightmap, GREEN is the world-sampled light, showing which source lights a ship's own blocks. Diagnostic only.")
        var debugFloodPaint = 0

    }

    class Server {
        @ConfigCategory(title = "Spilled water")
        val SpilledWater = SPILLED_WATER()

        class SPILLED_WATER {
            @ConfigEntry(description = "Time landed droplets can collect before evaporating, in seconds of loaded server tick time. Once enough water collects for a vanilla water layer, it becomes a finite puddle. Zero discards undersized droplets immediately.", min = 0.0, max = 60.0)
            var parcelCollectionSeconds = 2

            @ConfigEntry(description = "Lifetime of small settled water splashes in seconds of server tick time. Zero disables timed dissipation of placed puddles. Unloaded deposits are cleaned up after loading.", min = 0.0, max = 86400.0)
            var splashLifetimeSeconds = 60

            @ConfigEntry(description = "Water volume per block below which new spill deposits can dissipate, in full water blocks. Deposits reaching this volume remain finite puddles. Zero disables timed dissipation of landed puddles.", min = 0.0, max = 1.0)
            var splashVolumeThreshold = 0.25
        }

        @ConfigCategory(title = "Ship interactions")
        val ShipInteractions = SHIP_INTERACTIONS()

        class SHIP_INTERACTIONS {
            @ConfigEntry(description = "Let ships block sky light in mob spawn and mob light checks.")
            var shipShadows = true

            @ConfigEntry(description = "Random-tick falling blocks on ships so they fall if unsupported in world")
            var shipFallingBlockTicks = true
        }

        @ConfigCategory(title = "Block placement")
        val BlockPlacement = BLOCK_PLACEMENT()

        class BLOCK_PLACEMENT {
            @ConfigEntry(
                description = "If true, VS2 block placement additionally checks block obstructions across ship/world " +
                    "spaces so placement is denied when collision shapes intersect."
            )
            var enableBlockObstructionChecks = false

            @ConfigEntry(
                description = "If true, VS2 block placement additionally checks entity obstructions " +
                    "during cross-space placement so placement is denied when collision shapes intersect."
            )
            var enableEntityObstructionChecks = true
        }

        @ConfigCategory(title = "Distant ships")
        val DistantShips = DISTANT_SHIPS()

        class DISTANT_SHIPS {
            @ConfigEntry(
                description = "Send block snapshots of ships beyond the ship load distance to players whose view " +
                    "distance reaches them, so they can see those ships without loading them. Each player's " +
                    "view distance includes LOD mods such as Distant Horizons."
            )
            var enabled = true

            @ConfigEntry(
                description = "Largest ship render distance a player can ask for, in blocks. Any positive value " +
                    "sets that limit. 0 picks one: with Distant Horizons, the LOD distance its server config " +
                    "allows (the larger of maxSyncOnLoadRequestDistance and maxGenerationRequestDistance); " +
                    "without it, the server's view distance, at least 32 chunks. Players still get no more than " +
                    "their own ship render distance.",
                min = 0.0,
                max = 65536.0
            )
            var maxRenderDistanceBlocks = 0

            @ConfigEntry(
                description = "Ticks between position updates for moving distant ships.",
                min = 1.0,
                max = 100.0
            )
            var transformUpdateIntervalTicks = 4

            @ConfigEntry(
                description = "Ticks between checks of which ships each player should have as distant ships. Lower " +
                    "values pick up ships entering or leaving a player's ship render distance sooner, at more " +
                    "server cost per player.",
                min = 1.0,
                max = 200.0
            )
            var reevaluateIntervalTicks = 10

            @ConfigEntry(
                description = "Extra distance, in blocks, past a player's ship render distance before a distant ship " +
                    "they already have is removed. Keeps ships at the edge of the render distance from appearing " +
                    "and disappearing as they move back and forth across it.",
                min = 0.0,
                max = 1024.0
            )
            var removalMarginBlocks = 64

            @ConfigEntry(
                description = "Fraction of the ship load distance beyond which a ship the player has loaded is also " +
                    "sent as a hidden distant copy, so it stays visible the moment it unloads. Lower values send " +
                    "copies earlier, using more bandwidth for ships that may never unload.",
                min = 0.0,
                max = 1.0
            )
            var preloadDistanceFraction = 0.75

            @ConfigEntry(
                description = "Ticks to wait after a block change on a ship before its distant copies are sent again.",
                min = 1.0,
                max = 1200.0
            )
            var blockUpdateDelayTicks = 40

            @ConfigEntry(
                description = "Distant ships each player is sent blocks for per tick. Big ships are sent in " +
                    "parts over several ticks, paced by maxKilobytesPerPlayerPerTick.",
                min = 1.0,
                max = 64.0
            )
            var snapshotsPerPlayerPerTick = 2

            @ConfigEntry(
                description = "Maximum distant ship snapshot data sent to each player per tick, in kilobytes. " +
                    "A single message larger than this budget can still be sent once credits refill, then pauses " +
                    "further messages until the budget catches up.",
                min = 16.0,
                max = 8192.0
            )
            var maxKilobytesPerPlayerPerTick = 512
        }

        @ConfigCategory(title = "Create")
        val Create = CREATE()

        class CREATE {
            @ConfigEntry(
                description = "Adds contraptions to the ship collider"
            )
            var enableContraptionCollisions = true
        }

        @ConfigCategory(title = "FTB Chunks")
        val FTBChunks = FTBCHUNKS()

        class FTBCHUNKS {
            @ConfigEntry(
                description = "Are Ships protected by FTB Chunk Claims?"
            )
            var shipsProtectedByClaims = true

            @ConfigEntry(
                description = "Are ships protected outside of build height (max and min)?"
            )
            var shipsProtectionOutOfBuildHeight = false
        }

        @ConfigCategory(title = "ComputerCraft")
        val ComputerCraft = COMPUTERCRAFT()

        class COMPUTERCRAFT {
            @ConfigEntry(
                description = "Turtles leaving scaled up/down ship may cause issues" +
                    "Enable/Disable Turtles Leaving Scaled Ships?"
            )
            var canTurtlesLeaveScaledShips = false
        }

        @ConfigCategory(title = "Weather 2")
        val Weather2 = WEATHER2()

        class WEATHER2 {
            @ConfigEntry(
                description = "If VS ships are affected by Weather2"
            )
            var enableWeatherCompat = true

            @ConfigEntry(
                description = "How much Weather 2's wind affects VS ships"
            )
            var windMultiplier = 0.1f

            @ConfigEntry(
                description = "The maximum velocity a VS ship can travel because of wind"
            )
            var windMaxVel = 20.0f

            @ConfigEntry(
                description = "In what range storms affect VS ships"
            )
            var stormRange = 150.0

            @ConfigEntry(
                description = "Storm effect dampening on VS ships"
            )
            var stormDampening = 0.0f
        }

        @ConfigCategory(title = "Dynmap")
        val Dynmap = DYNMAP()

        class DYNMAP {
            @ConfigEntry(description = "Show Ships as Icon Markers on Dynmap")
            var showIconMarkers = true
            @ConfigEntry(description = "Show Ships as Polyline Markers on Dynmap")
            var showPolylineMarkers = true
            @ConfigEntry(description = "Show the Ship ID in the label")
            var showShipId = true
            @ConfigEntry(description = "Show the Ship Mass in the label")
            var showShipMass = true
        }

        @ConfigCategory(title = "CBC")
        val Cbc = CBC()

        @ConfigCategory(title = "Performance")
        val Performance = PERFORMANCE()

        class CBC {
            @ConfigEntry(description = "Should cannon shots apply a recoil force to ships")
            var shellRecoil = false
            @ConfigEntry(description = "The force multiplier applied to recoil on ships")
            var shellRecoilMult = 500000.0
        }

        class PERFORMANCE {
            @ConfigEntry(
                description = "Maximum number of ship chunk watch tasks processed per server tick.",
                min = 1.0,
                max = 4096.0
            )
            var shipChunkWatchTasksPerTick = 128

            @ConfigEntry(
                description = "Maximum number of ship chunk unwatch tasks processed per server tick.",
                min = 1.0,
                max = 4096.0
            )
            var shipChunkUnwatchTasksPerTick = 256

            @ConfigEntry(
                description = "Minimum number of ship terrain chunks registered with VS core per server level " +
                    "tick. This acts as the floor of the time-based ingestion budget (see " +
                    "shipTerrainChunkLoadMillisPerTick): at least this many chunks are processed every tick, " +
                    "even when the time budget is already exhausted, so terrain ingestion always makes progress.",
                min = 1.0,
                max = 4096.0
            )
            var shipTerrainChunkLoadsPerTick = 64

            @ConfigEntry(
                description = "Wall-clock budget in milliseconds for registering ship terrain chunks with VS " +
                    "core each server level tick. After the shipTerrainChunkLoadsPerTick floor is met, " +
                    "ingestion continues until this much time has elapsed. On ticks with headroom this lets " +
                    "hundreds of chunks activate physics at once instead of serializing large fleets over " +
                    "many seconds, while overloaded ticks stay bounded near the floor.",
                min = 0.0,
                max = 100.0
            )
            var shipTerrainChunkLoadMillisPerTick = 2

            @ConfigEntry(
                description = "Maximum number of ship terrain chunks unregistered from VS core per server level tick.",
                min = 1.0,
                max = 4096.0
            )
            var shipTerrainChunkUnloadsPerTick = 64

            @ConfigEntry(
                description = "Maximum number of ship chunk packets sent to players per server tick. Chunk " +
                    "watch tasks queue their packet sends and a budgeted drain executes them, so a wave of " +
                    "chunk-ticket promotions completing in the same tick cannot serialize thousands of chunk " +
                    "packets in a single tick.",
                min = 1.0,
                max = 4096.0
            )
            var shipChunkSendsPerTick = 256

            @ConfigEntry(
                description = "How often (in ticks) the natural-mob-spawn pass runs for each ship. " +
                    "1 = every spawn cycle (vanilla parity). Higher values stagger ships across ticks " +
                    "and reduce the per-tick spawning cost of large ships carrying a whole population " +
                    "(e.g. a village on a ship), at the cost of proportionally slower spawning on ships.",
                min = 1.0,
                max = 200.0
            )
            var shipMobSpawnIntervalTicks = 1

            @ConfigEntry(
                description = "EXPERIMENTAL. Load active ship chunks with radius-zero SHIP_CHUNK tickets " +
                    "(level 33 / FULL) instead of vanilla FORCED tickets (level 31), which avoids the " +
                    "propagated FULL chunk ring (~25-45 extra loaded chunks per ship). When enabled, " +
                    "compatibility shims report those FULL-only chunks as ticking and run their block/" +
                    "random tick pass directly. Leave off unless you are testing the reduced-chunk-footprint " +
                    "ship loading."
            )
            var useRadiusZeroShipChunkTickets = false
        }


        @ConfigEntry(
            description = "By default, the vanilla server prevents block interacts past a certain distance " +
                "to prevent cheat clients from breaking blocks halfway across the map. " +
                "This approach breaks down in the face of extremely large ships, " +
                "where the distance from the block origin to the nearest face is greater " +
                "than the interact distance check allows."
        )
        var enableInteractDistanceChecks = true

        @ConfigEntry(description = "Force multiplier for flowing fluids pushing ships")
        var fluidWindSpeedScale = 10.0

        @ConfigEntry(
            description = "If true, teleportation into the shipyard is redirected to " +
                "the ship it belongs to instead."
        )
        var transformTeleports = true

        @ConfigEntry(
            description = "By default, the server checks that player movement is legal, and if it isn't, " +
                "rubber-bands the player with the infamous \"moved too quickly\" message. Since players on VS ships " +
                "will move illegally, they will be affected by this check frequently. This option disables that " +
                "check. (it doesn't work very well anyway, don't worry)"
        )
        var enableMovementChecks = false

        @ConfigEntry(
            description = "If true, when a player disconnects, their position on the ship is saved such that " +
                "if the ship is moved, when they reconnect they will be teleported to the same position in the ship " +
                "as they left, instead of being left behind."
        )
        var teleportReconnectedPlayers = true

        @ConfigEntry(
            description = "If true, when a mob gets unloaded, its position on a ship is saved such that " +
                "if the ship is moved, when the mob loads back in it will be teleported to the same position in the ship." +
                " This helps prevent mobs from falling off of ships."
        )
        var saveMobsPositionOnShip = true

        @ConfigEntry(
            description = "If true, prevents water and other fluids from flowing out of the ship's bounding box."
        )
        var preventFluidEscapingShip = true

        @ConfigEntry(
            description = "If true, prevents vines from growing beyond the ship's bounding box."
        )
        var preventVinesEscapingShip = true

        @ConfigEntry(
            description = "Blast force in newtons of a TNT explosion at the center of the explosion."
        )
        var explosionBlastForce = 70000.0

        @ConfigEntry(
            description = "Allow natural mob spawning on ships"
        )
        var allowMobSpawns = true

        @ConfigEntry(
            description = "Allow pathfinding on ships"
        )
        var aiOnShips = true

        @ConfigEntry(
            description = "Scale of the mini ship creator"
        )
        var miniShipSize = 0.5

        @ConfigEntry(
            description = "Minimum scale of ships"
        )
        var minScaling = 0.25

        @ConfigEntry(
            description = "If players can see block info (mass, friction, elasticity). Disabling this will also disable JEI search."
        )
        var allowBlockInfo = true // they call me jade because i be showin block info

        @ConfigEntry(
            description = "Default mass for blocks that do not have it defined in data or code. Blocks with masses below 100 float in water"
        )
        var defaultBlockMass = 1000.0

        @ConfigEntry(
            description = "Default elasticity coefficient for blocks. Higher values make blocks more bouncy"
        )
        var defaultBlockElasticity = 0.3

        @ConfigEntry(
            description = "Default friction coefficient for blocks. Lower values make blocks more slippery"
        )
        var defaultBlockFriction = 0.5

        @ConfigEntry(
            description = "Fallback hardness when a block has no datapack override and its Minecraft hardness cannot be read during registration"
        )
        var defaultBlockHardness = 1.0

        @ConfigEntry(
            description = "Target velocity (m/s) a piston push/pull applies to a ship's contact point"
        )
        var pistonPushSpeed = 10.2

        @ConfigEntry(
            description = "Enable splitting in worldspace. (Experimental!)"
        )
        var enableWorldSplitting = false

        @ConfigEntry(
            description = "The default grace timer for splitting. A split won't occur after a block break at a position until this many ticks have passed. Note that setting this too high may prevent things like explosions from properly launching split ships. (in ticks)"
        )
        var defaultSplitGraceTimer = 2

        @ConfigEntry(
            description = "When a fully-contained vanilla structure is assembled into a ship, move its structure metadata (start + chunk references) onto the ship so in_structure advancements and other structure lookups keep working there."
        )
        var relocateStructureMetadata = true

        @ConfigEntry(
            description = "The offset (in blocks) from the death-height ships will stop falling at. To disable saving ships from falling into the void, you need a dimension property datapack."
        )
        var voidShipOffset = -3

        @ConfigCategory(title = "Commands")
        val Commands = COMMANDS()

        class COMMANDS {
            @ConfigEntry(
                description = "The permission level required to use the /vs delete command",
                min = 0.0,
                max = 4.0
            )
            var deleteShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs get-ship command",
                min = 0.0,
                max = 4.0
            )
            var getShipCommandPerms = 0

            @ConfigEntry(
                description = "The permission level required to use the /vs get-air and /vs get-gravity command",
                min = 0.0,
                max = 4.0
            )
            var getAirValuesPerms = 0

            @ConfigEntry(
                description = "The permission level required to use the /vs rename command",
                min = 0.0,
                max = 4.0
            )
            var renameShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs remass command",
                min = 0.0,
                max = 4.0
            )
            var remassShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs scale command",
                min = 0.0,
                max = 4.0
            )
            var scaleShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs set-static command",
                min = 0.0,
                max = 4.0
            )
            var setStaticShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs teleport command",
                min = 0.0,
                max = 4.0
            )
            var teleportShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs backend command",
                min = 0.0,
                max = 4.0
            )
            var changeBackendCommandPerms = 4

            @ConfigEntry(
                description = "The permission level required to use the /vs dry command",
                min = 0.0,
                max = 4.0
            )
            var dryShipCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs apply (force/torque) command",
                min = 0.0,
                max = 4.0
            )
            var applyCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs config (get/set) command",
                min = 0.0,
                max = 4.0
            )
            var configCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs gravity command",
                min = 0.0,
                max = 4.0
            )
            var setGravityCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs splitting command",
                min = 0.0,
                max = 4.0
            )
            var setSplittingCommandPerms = 2

            @ConfigEntry(
                description = "The permission level required to use the /vs collision command",
                min = 0.0,
                max = 4.0
            )
            var collisionCommandPerms = 2
        }
    }

    class Common
}
