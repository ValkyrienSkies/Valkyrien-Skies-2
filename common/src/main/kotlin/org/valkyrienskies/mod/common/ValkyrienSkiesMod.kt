package org.valkyrienskies.mod.common

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.module.SimpleModule
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.TagKey
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.levelgen.structure.Structure
import net.minecraft.world.level.border.BorderChangeListener
import net.minecraft.world.level.border.WorldBorder
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.internal.world.VsiPhysicsTicks
import org.valkyrienskies.core.internal.VsiCore
import org.valkyrienskies.core.internal.VsiCoreClient
import org.valkyrienskies.mod.api.BlockEntityPhysicsListener
import org.valkyrienskies.mod.api.EntityPhysicsListener
import org.valkyrienskies.mod.api.SeatedControllingPlayer
import org.valkyrienskies.mod.api.dimensionId
import org.valkyrienskies.mod.api.getShipManagingBlock
import org.valkyrienskies.mod.api_impl.events.VsApiImpl
import org.valkyrienskies.mod.common.blockentity.TestAntigravBlockEntity
import org.valkyrienskies.mod.common.blockentity.TestHingeBlockEntity
import org.valkyrienskies.mod.common.blockentity.TestThrusterBlockEntity
import org.valkyrienskies.mod.common.config.DimensionParametersResolver
import org.valkyrienskies.mod.common.debug.ShipDebugMetadata
import org.valkyrienskies.mod.common.entity.ShipMountingEntity
import org.valkyrienskies.mod.common.entity.VSPhysicsEntity
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.assembly.ShipModelOffset
import org.valkyrienskies.mod.common.assembly.ShipWelder
import org.valkyrienskies.mod.common.jackson.BlockPosDeserializer
import org.valkyrienskies.mod.common.jackson.BlockPosKeyDeserializer
import org.valkyrienskies.mod.common.jackson.BlockPosKeySerializer
import org.valkyrienskies.mod.common.jackson.BlockPosSerializer
import org.valkyrienskies.mod.common.networking.VSGamePackets
import org.valkyrienskies.mod.common.portals.ShipPortalRegistry
import org.valkyrienskies.mod.common.util.BuoyancyHandlerAttachment
import org.valkyrienskies.mod.common.util.GameToPhysicsAdapter
import org.valkyrienskies.mod.common.util.FractureEventHandler
import org.valkyrienskies.mod.common.util.ImpactCrackOverlay
import org.valkyrienskies.core.api.events.BlockCrackEvents
import org.valkyrienskies.mod.common.util.CollisionDisablerAttachment
import org.valkyrienskies.mod.common.util.ImpactFractureHandler
import org.valkyrienskies.mod.common.util.CollisionEffectHandler
import org.valkyrienskies.mod.common.util.CollisionSoundHandler
import org.valkyrienskies.mod.common.util.ShipGravityAttachment
import org.valkyrienskies.mod.common.util.ShipSettings
import org.valkyrienskies.mod.common.util.SplitHandler
import org.valkyrienskies.mod.common.util.SplittingDisablerAttachment
import org.valkyrienskies.mod.common.util.VoidAttachment
import org.valkyrienskies.mod.common.util.WorldBorderAttachment
import org.valkyrienskies.mod.common.util.refreshPhysicsListenerOwners
import org.valkyrienskies.mod.common.util.splitSettings
import org.valkyrienskies.mod.compat.LoadedMods
import org.valkyrienskies.mod.compat.immersiveportals.ImmersiveShipPortals
import org.valkyrienskies.mod.mixinducks.client.world.ClientChunkCacheDuck
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import org.valkyrienskies.mod.util.MixedDistanceTracker
import org.valkyrienskies.mod.util.PlatformUtils
import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap

object ValkyrienSkiesMod {
    const val MOD_ID = "valkyrienskies"

    lateinit var TEST_CHAIR: Block
    lateinit var TEST_HINGE: Block
    lateinit var TEST_FLAP: Block
    lateinit var TEST_WING: Block
    lateinit var TEST_SPHERE: Block
    lateinit var TEST_THRUSTER: Block
    lateinit var TEST_ANTIGRAV: Block
    lateinit var CONNECTION_CHECKER_ITEM: Item
    lateinit var SHIP_CREATOR_ITEM: Item
    lateinit var SHIP_REMOVER_ITEM: Item
    lateinit var SHIP_ASSEMBLER_ITEM: Item
    lateinit var SHIP_WELDER_ITEM: Item
    lateinit var DEBUG_GRAVITRON_ITEM: Item
    lateinit var SHIP_CREATOR_ITEM_SMALLER: Item
    lateinit var AREA_ASSEMBLER_ITEM: Item
    lateinit var CLASSIC_AREA_ASSEMBLER_ITEM: Item
    lateinit var PHYSICS_ENTITY_CREATOR_ITEM: Item
    lateinit var SHIP_MOUNTING_ENTITY_TYPE: EntityType<ShipMountingEntity>
    lateinit var PHYSICS_ENTITY_TYPE: EntityType<VSPhysicsEntity>
    lateinit var TEST_HINGE_BLOCK_ENTITY_TYPE: BlockEntityType<TestHingeBlockEntity>
    lateinit var TEST_THRUSTER_BLOCK_ENTITY_TYPE: BlockEntityType<TestThrusterBlockEntity>
    lateinit var TEST_ANTIGRAV_BLOCK_ENTITY_TYPE: BlockEntityType<TestAntigravBlockEntity>

    private val dimensionalGTPAs = ConcurrentHashMap<DimensionId, GameToPhysicsAdapter>()

    val VS_CREATIVE_TAB = ResourceKey.create(Registries.CREATIVE_MODE_TAB, ResourceLocation("valkyrienskies"))

    val ASSEMBLE_BLACKLIST: TagKey<Block> =
        TagKey.create(Registries.BLOCK, ResourceLocation(MOD_ID, "assemble_blacklist"))

    @JvmField
    val STRUCTURE_RELOCATION_BLACKLIST: TagKey<Structure> =
        TagKey.create(Registries.STRUCTURE, ResourceLocation(MOD_ID, "relocation_blacklist"))

    @JvmField
    val NO_NATURAL_SHIP_SPAWN: TagKey<EntityType<*>> =
        TagKey.create(Registries.ENTITY_TYPE, ResourceLocation(MOD_ID, "no_natural_ship_spawn"))

    @JvmStatic
    var currentServer: MinecraftServer? = null

    @JvmStatic
    val vsCoreProvider: VSCoreProvider by lazy {
        val loader = ServiceLoader.load(VSCoreProvider::class.java, VSCoreProvider::class.java.classLoader)

        loader.findFirst().orElseThrow {
            IllegalStateException("No VSCoreProvider implementation found via ServiceLoader!")
        }
    }

    @JvmStatic
    val platformUtils by lazy {
        ServiceLoader.load(PlatformUtils::class.java, PlatformUtils::class.java.classLoader)
            .findFirst()
            .orElseThrow {
                IllegalStateException("No PlatformUtils implementation found via ServiceLoader!")
            }
    }

    @JvmStatic
    val vsCore: VsiCore = vsCoreProvider.newVSCore()

    @JvmStatic
    val vsCoreClient get() = vsCore as VsiCoreClient

    @JvmStatic
    val api by lazy {
        VsApiImpl(vsCore)
    }

    val blockEntityPhysListeners: ConcurrentHashMap<DimensionId, ConcurrentHashMap<BlockPos, Pair<ShipId?, BlockEntityPhysicsListener>>> =
        ConcurrentHashMap()
    val entityPhysListeners: ConcurrentHashMap<DimensionId, ConcurrentHashMap<Int, EntityPhysicsListener>> =
        ConcurrentHashMap()

    @JvmStatic
    lateinit var splitHandler: SplitHandler

    @OptIn(PhysTickOnly::class, GameTickOnly::class)
    fun init() {
        val core = this.vsCore
        if (System.getProperty("vs.traceMixedDistances").toBoolean()) MixedDistanceTracker.enable()

        ShipPortalRegistry.init()
        if (LoadedMods.immersivePortals) ImmersiveShipPortals.init()
        BlockStateInfo.init()
        VSGamePackets.register()
        VSGamePackets.registerHandlers()

        // region Register BlockPos for serialization in force inducers
        val aabbModule = SimpleModule()
        aabbModule.addSerializer(BlockPos::class.java, BlockPosSerializer())
        aabbModule.addDeserializer(BlockPos::class.java, BlockPosDeserializer())
        aabbModule.addKeySerializer(BlockPos::class.java, BlockPosKeySerializer())
        aabbModule.addKeyDeserializer(BlockPos::class.java, BlockPosKeyDeserializer())
        val mapper = ObjectMapper()
        mapper.registerModule(aabbModule)
        // end region

        CollisionEffectHandler.init(core)
        CollisionEffectHandler.register(CollisionSoundHandler)
        splitHandler = SplitHandler(this.vsCore.hooks.enableBlockEdgeConnectivity, this.vsCore.hooks.enableBlockCornerConnectivity)

        core.registerAttachment(ShipSettings::class.java)
        core.registerAttachment(ShipDebugMetadata::class.java)
        core.registerAttachment(ShipModelOffset::class.java)
        core.registerAttachment(SeatedControllingPlayer::class.java) {
            useLegacySerializer()
        }
        core.registerAttachment(CollisionDisablerAttachment::class.java)
        core.registerAttachment(SplittingDisablerAttachment::class.java) {
            useLegacySerializer()
        }
        core.registerAttachment(BuoyancyHandlerAttachment::class.java)
        core.registerAttachment(ShipGravityAttachment::class.java)
        // Old rowing attachments contain no saved gameplay state.
        core.registerAttachmentForRemoval("org.valkyrienskies.mod.common.util.ShovelRowingAttachment")
        core.registerAttachment(WorldBorderAttachment::class.java)
        core.registerAttachment(VoidAttachment::class.java)

        core.shipLoadEvent.on { event ->
            val splitSettings = event.ship.splitSettings()
            event.ship.setAttachment(BuoyancyHandlerAttachment())
            event.ship.setAttachment(WorldBorderAttachment())
            event.ship.setAttachment(VoidAttachment())
            event.ship.getAttachment(CollisionDisablerAttachment::class.java)?.markDirty()
            val level = currentServer?.allLevels?.firstOrNull { it.dimensionId == event.ship.chunkClaimDimension }
            // Maybe we should perf test this?
            level?.let {
                if (splitSettings.recheckOnLoad) splitHandler.queueSplit(it, event.ship.id)
                CollisionDisablerAttachment.GroundBodyIdHolder.dimensionToGroundBodyIdImmutable = level.shipObjectWorld.dimensionToGroundBodyIdImmutable
                event.ship.getAttachment(WorldBorderAttachment::class.java)!!.border = it.worldBorder
                if (!(DimensionParametersResolver.dimensionMap[level.dimensionId]?.disableVoidSaving ?: false)) {
                    event.ship.getAttachment(VoidAttachment::class.java)!!.lowestHeight = it.yRange.minY + (DimensionParametersResolver.dimensionMap[level.dimensionId]?.voidHeight ?: -64)
                } else {
                    event.ship.getAttachment(VoidAttachment::class.java)!!.lowestHeight = null
                }
            }
        }

        core.fractureEvent.on { event ->
            FractureEventHandler.onFracture(event)
        }
        (core as? BlockCrackEvents)?.blockCrackEvent?.on { event ->
            currentServer?.getLevelFromDimensionId(event.dimensionId)?.let { ImpactCrackOverlay.update(it, event) }
        }
        ImpactFractureHandler.enabled = false

        core.collisionStartEvent.on { event ->
            ImpactFractureHandler.onCollision(event)
        }
        ImpactFractureHandler.logRegistered()

        VSGameEvents.shipPositionsUpdated.on { level ->
            // Registration can precede ship ownership becoming available during assembly/loading.
            // Resolve ownership on the game thread; physics callbacks only read the published ID.
            blockEntityPhysListeners[level.dimensionId]?.let { listeners ->
                refreshPhysicsListenerOwners(listeners) { pos -> level.getShipManagingBlock(pos)?.id }
            }
        }
        VSGameEvents.serverStopped.on {
            dimensionalGTPAs.clear()
            entityPhysListeners.clear()
            blockEntityPhysListeners.clear()
        }

        core.physTickEvent.on { event ->
            ShipWelder.physTick(event.world)
            dimensionalGTPAs[event.world.dimension]?.physTick(event.world, event.delta)
            blockEntityPhysListeners.getOrPut(event.world.dimension, { ConcurrentHashMap() }).forEach { pos, infoPair ->
                val shipId = infoPair.first
                val listener = infoPair.second
                val ship = if (shipId != null) {
                    event.world.getShipById(shipId)
                } else {
                    null
                }
                listener.physTick(ship, event.world)
            }
            entityPhysListeners.getOrPut(event.world.dimension, { ConcurrentHashMap() }).forEach { _, listener ->
                listener.physTick(event.world)
            }
        }
        core.shipUnloadEventClient.on { event ->
            val level = Minecraft.getInstance().level
            if (level != null) {
                (level.getChunkSource() as ClientChunkCacheDuck).`vs$removeShip`(event.ship)
            }
            val player = Minecraft.getInstance().player
            if (player is PlayerKnownShipsDuck) {
                player.vs_removeKnownShip(event.ship.id)
            }
        }


    }

    @JvmStatic
    fun finishGameTick(ticks: VsiPhysicsTicks) {
        val coalesce = ticks.frozen || ticks.targetRate < 20
        dimensionalGTPAs.values.forEach { it.finishGameTick(coalesce) }
    }

    internal fun onFrozenPhysicsTick(level: PhysLevel) {
        dimensionalGTPAs[level.dimension]?.applyChanges(level, frozen = true)
    }

    @JvmStatic
    fun getOrCreateGTPA(dimensionId: DimensionId): GameToPhysicsAdapter {
        return dimensionalGTPAs.getOrPut(dimensionId) { GameToPhysicsAdapter() }
    }

    fun addBlockEntityPhysTicker(
        dimensionId: DimensionId, pos: BlockPos, blockEntity: BlockEntityPhysicsListener
    ) {
        val level = (blockEntity as BlockEntity).level ?: return
        if (level.isClientSide) return
        var shipId : ShipId? = null
        if (!level.isClientSide) {
            val ship = level.getShipManagingBlock(pos)
            shipId = ship?.id
        }
        blockEntityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() })[pos] = Pair(shipId, blockEntity)
    }

    fun getBlockEntityPhysTicker(dimensionId: DimensionId, pos: BlockPos): BlockEntityPhysicsListener? {
        return blockEntityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() })[pos]?.second
    }

    fun removeBlockEntityPhysTicker(pos: BlockPos, dimensionId: DimensionId) {
        blockEntityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() }).remove(pos)
    }

    fun addEntityPhysTicker(
        dimensionId: DimensionId, entity: Entity
    ) {
        if (entity.level() == null || entity.level().isClientSide) return
        entityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() })[entity.id] = entity as EntityPhysicsListener
    }

    fun removeEntityPhysTicker(entity: Entity, dimensionId: DimensionId) {
        entityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() }).remove(entity.id)
    }

    fun getEntityPhysTicker(dimensionId: DimensionId, entityId: Int): EntityPhysicsListener? {
        return entityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() })[entityId]
    }

    fun getEntityPhysTicker(dimensionId: DimensionId, entity: Entity): EntityPhysicsListener? {
        return entityPhysListeners.getOrPut(dimensionId, { ConcurrentHashMap() })[entity.id]
    }

    @JvmStatic
    fun initClient() {
    }

    fun onLevelLoaded(level: ServerLevel) {
        level.worldBorder.addListener(ShipBorderChangeListener(level))
    }

    /**
     * Our shipLoaded event handler takes care of ships which are loading in, they query the current world border.
     *
     * This listener is only to update the _already_ loaded ships with the new border.
     */
    private class ShipBorderChangeListener(val level: ServerLevel) : BorderChangeListener {
        override fun onBorderSizeSet(worldBorder: WorldBorder, d: Double) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderSizeLerping(
            worldBorder: WorldBorder, d: Double, e: Double,
            l: Long
        ) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderCenterSet(
            worldBorder: WorldBorder, d: Double, e: Double
        ) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderSetWarningTime(worldBorder: WorldBorder, i: Int) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderSetWarningBlocks(
            worldBorder: WorldBorder, i: Int
        ) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderSetDamagePerBlock(
            worldBorder: WorldBorder, d: Double
        ) {
            updateAllLoadedShips(worldBorder)
        }

        override fun onBorderSetDamageSafeZOne(
            worldBorder: WorldBorder, d: Double
        ) {
            updateAllLoadedShips(worldBorder)
        }

        private fun updateAllLoadedShips(worldBorder: WorldBorder) {
            val loadedShips = level.allShips.filter { ship -> ship is LoadedServerShip }
            loadedShips.forEach { ship ->
                (ship as LoadedServerShip).getAttachment(WorldBorderAttachment::class.java)!!.border = worldBorder
            }
        }
    }

}
