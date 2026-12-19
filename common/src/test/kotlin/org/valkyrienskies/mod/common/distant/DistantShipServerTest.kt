package org.valkyrienskies.mod.common.distant

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import io.netty.buffer.Unpooled
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.core.IdMap
import net.minecraft.core.Registry
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.server.Bootstrap
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ChunkMap
import net.minecraft.server.level.ServerChunkCache
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.PlayerList
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.lighting.LayerLightEventListener
import net.minecraft.world.level.lighting.LevelLightEngine
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBi
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.core.api.util.functions.IntBinaryConsumer
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider
import org.valkyrienskies.mod.common.VS2ChunkAllocator
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.networking.PacketDistantShip
import org.valkyrienskies.mod.common.networking.PacketDistantShipSections
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips
import org.valkyrienskies.mod.common.util.DimensionIdProvider
import org.valkyrienskies.mod.mixin.accessors.server.level.ChunkMapAccessor
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.stream.Stream

class DistantShipServerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val sentPackets = mutableListOf<Any>()
    private var prevEnabled = true
    private var prevMaxRenderDistanceBlocks = 0
    private var prevMaxKbPerTick = 512
    private var prevBlockUpdateDelay = 40
    private var prevTransformInterval = 4
    private var prevSnapshotsPerTick = 2

    @BeforeEach
    fun setUp() {
        sentPackets.clear()
        val cfg = VSGameConfig.SERVER.DistantShips
        prevEnabled = cfg.enabled
        prevMaxRenderDistanceBlocks = cfg.maxRenderDistanceBlocks
        prevMaxKbPerTick = cfg.maxKilobytesPerPlayerPerTick
        prevBlockUpdateDelay = cfg.blockUpdateDelayTicks
        prevTransformInterval = cfg.transformUpdateIntervalTicks
        prevSnapshotsPerTick = cfg.snapshotsPerPlayerPerTick

        cfg.enabled = true
        cfg.maxRenderDistanceBlocks = 0
        cfg.maxKilobytesPerPlayerPerTick = 512
        cfg.blockUpdateDelayTicks = 1
        cfg.transformUpdateIntervalTicks = 1
        cfg.snapshotsPerPlayerPerTick = 4

        DistantShipServer.resetForTest()
        DistantShipServer.packetSender = { _, packet -> sentPackets.add(packet) }
        DistantShipServer.backgroundExecutor = Executor { it.run() }
        mockkObject(VS2ChunkAllocator)
        every { VS2ChunkAllocator.isChunkInShipyardCompanion(any(), any()) } returns true
    }

    @AfterEach
    fun tearDown() {
        DistantShipServer.resetForTest()
        val cfg = VSGameConfig.SERVER.DistantShips
        cfg.enabled = prevEnabled
        cfg.maxRenderDistanceBlocks = prevMaxRenderDistanceBlocks
        cfg.maxKilobytesPerPlayerPerTick = prevMaxKbPerTick
        cfg.blockUpdateDelayTicks = prevBlockUpdateDelay
        cfg.transformUpdateIntervalTicks = prevTransformInterval
        cfg.snapshotsPerPlayerPerTick = prevSnapshotsPerTick
        unmockkAll()
    }

    private fun fakeBiomeRegistry(): Registry<Biome> {
        val biome = mockk<Biome>(relaxed = true)
        val plainsHolder = mockk<Holder.Reference<Biome>>(relaxed = true)
        every { plainsHolder.value() } returns biome
        val idMap = object : IdMap<Holder<Biome>> {
            override fun getId(value: Holder<Biome>): Int = if (value === plainsHolder) 0 else -1
            override fun byId(index: Int): Holder<Biome>? = if (index == 0) plainsHolder else null
            override fun size(): Int = 1
            override fun iterator(): MutableIterator<Holder<Biome>> = mutableListOf<Holder<Biome>>(plainsHolder).iterator()
        }
        val biomes = mockk<Registry<Biome>>(relaxed = true)
        every { biomes.getHolder(Biomes.PLAINS) } returns Optional.of(plainsHolder)
        every { biomes.asHolderIdMap() } returns idMap
        every { biomes.holders() } answers { Stream.of(plainsHolder) }
        return biomes
    }

    private fun mockSection(isAir: () -> Boolean, payloadBytes: () -> Int): LevelChunkSection {
        val states = mockk<PalettedContainer<BlockState>>(relaxed = true)
        every { states.copy() } returns states
        every { states.count(any()) } answers {
            if (!isAir()) {
                firstArg<PalettedContainer.CountConsumer<BlockState>>().accept(Blocks.STONE.defaultBlockState(), 1)
            }
        }
        every { states.write(any()) } answers {
            firstArg<FriendlyByteBuf>().writeBytes(ByteArray(payloadBytes()))
        }
        val section = mockk<LevelChunkSection>(relaxed = true)
        every { section.hasOnlyAir() } answers { isAir() }
        every { section.states } returns states
        every { section.write(any()) } answers {
            firstArg<FriendlyByteBuf>().writeBytes(ByteArray(payloadBytes()))
        }
        return section
    }

    private inner class Harness {
        val dimension = "minecraft:dimension:minecraft:overworld"
        val shipId = 101L
        val chunkX = 0
        val chunkZ = 0
        val uuid: UUID = UUID.randomUUID()

        var posX = 200.0
        var hasShipAABB = true
        var isDedicatedServer = false
        var viewDistance = 10
        var activePlayers: MutableList<ServerPlayer>
        var loadedChunk: LevelChunk?
        var readFutureFactory: () -> CompletableFuture<Optional<CompoundTag>> = {
            CompletableFuture.completedFuture(Optional.empty())
        }
        var sectionHasOnlyAir = false
        var sectionPayloadBytes = 256
        val knownShips = LongOpenHashSet()

        val shipWorld = mockk<VsiServerShipWorld>(relaxed = true)
        val server = mockk<MinecraftServer>(relaxed = true, moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
        val level = mockk<ServerLevel>(relaxed = true, moreInterfaces = arrayOf(DimensionIdProvider::class))
        val chunkSource = mockk<ServerChunkCache>(relaxed = true)
        val chunkMap = mockk<ChunkMap>(relaxed = true, moreInterfaces = arrayOf(ChunkMapAccessor::class))
        val player = mockk<ServerPlayer>(relaxed = true, moreInterfaces = arrayOf(PlayerKnownShipsDuck::class))
        val ship = mockk<ServerShip>(relaxed = true)
        val lightEngine = mockk<LevelLightEngine>(relaxed = true)
        val emptyLightListener = mockk<LayerLightEventListener>(relaxed = true)
        val biomes = fakeBiomeRegistry()

        val allShips = mutableListOf<ServerShip>()
        val shipsById = HashMap<Long, ServerShip>()
        val shipsByChunk = HashMap<Long, ServerShip>()
        val loadedChunksByPos = HashMap<Long, LevelChunk?>()

        init {
            val section = mockSection({ sectionHasOnlyAir }, { sectionPayloadBytes })
            val chunk = mockk<LevelChunk>(relaxed = true)
            every { chunk.pos } returns ChunkPos(chunkX, chunkZ)
            every { chunk.getSection(any()) } answers {
                if (firstArg<Int>() == 4) section else airSection()
            }
            loadedChunk = chunk
            loadedChunksByPos[ChunkPos.asLong(chunkX, chunkZ)] = chunk

            every { (level as DimensionIdProvider).dimensionId } returns dimension
            every { level.server } returns server
            every { level.minSection } returns 0
            every { level.maxSection } returns 16
            every { level.minBuildHeight } returns 0
            every { level.maxBuildHeight } returns 256
            every { level.getSectionIndexFromSectionY(any()) } answers { firstArg<Int>() }
            every { level.registryAccess().registryOrThrow(Registries.BIOME) } returns biomes
            every { (level as Level).chunkSource } returns chunkSource
            ServerLevel::class.java.getDeclaredField("chunkSource").apply { isAccessible = true }.set(level, chunkSource)
            every { level.lightEngine } returns lightEngine
            every { lightEngine.getLayerListener(any<LightLayer>()) } returns emptyLightListener
            every { emptyLightListener.getDataLayerData(any()) } returns null

            ServerChunkCache::class.java.getDeclaredField("chunkMap").apply { isAccessible = true }.set(chunkSource, chunkMap)
            every { chunkSource.getChunkNow(any(), any()) } answers {
                val cx = firstArg<Int>()
                val cz = secondArg<Int>()
                if (cx == chunkX && cz == chunkZ) loadedChunk else loadedChunksByPos[ChunkPos.asLong(cx, cz)]
            }
            every { (chunkMap as ChunkMapAccessor).callReadChunk(any()) } answers { readFutureFactory() }
            every { chunkMap.read(any()) } answers { readFutureFactory() }

            every { (server as IShipObjectWorldServerProvider).shipObjectWorld } returns shipWorld
            every { server.execute(any()) } answers { firstArg<Runnable>().run() }
            every { server.isSameThread } returns true
            every { server.tickCount } answers { serverTickCount }
            every { server.isDedicatedServer } answers { isDedicatedServer }
            val playerList = mockk<PlayerList>(relaxed = true)
            activePlayers = mutableListOf(player)
            every { server.playerList } returns playerList
            every { playerList.players } answers { activePlayers.toList() }
            every { playerList.getPlayer(any<UUID>()) } answers {
                val targetId = firstArg<UUID>()
                activePlayers.firstOrNull { it.uuid == targetId }
            }
            every { playerList.viewDistance } answers { viewDistance }

            every { player.uuid } returns uuid
            every { player.id } returns 0
            every { player.x } returns 0.0
            every { player.y } returns 64.0
            every { player.z } returns 0.0
            every { player.serverLevel() } returns level
            every { (player as PlayerKnownShipsDuck).vs_getKnownShips() } returns knownShips

            every { ship.id } returns shipId
            every { ship.chunkClaimDimension } returns dimension
            every { ship.shipAABB } answers { if (hasShipAABB) AABBi(0, 64, 0, 15, 79, 15) else null }
            every { ship.worldAABB } answers { AABBd(posX, 64.0, 0.0, posX + 16.0, 80.0, 16.0) }
            every { ship.transform } answers {
                val t = mockk<ShipTransform>(relaxed = true)
                every { t.position } returns Vector3d(posX, 64.0, 0.0)
                every { t.rotation } returns Quaterniond()
                every { t.scaling } returns Vector3d(1.0, 1.0, 1.0)
                every { t.positionInModel } returns Vector3d(0.0, 0.0, 0.0)
                t
            }
            every { ship.activeChunksSet.forEach(any()) } answers {
                firstArg<IntBinaryConsumer>().accept(chunkX, chunkZ)
            }

            allShips.add(ship)
            shipsById[shipId] = ship
            shipsByChunk[ChunkPos.asLong(chunkX, chunkZ)] = ship

            every { shipWorld.allShips.getIntersecting(any(), dimension) } answers {
                val box = AABBd(firstArg<AABBdc>())
                allShips.filter { it.shipAABB != null && box.intersectsAABB(AABBd(it.worldAABB)) }
            }
            every { shipWorld.allShips.getById(any()) } answers { shipsById[firstArg<Long>()] }
            every { shipWorld.allShips.getByChunkPos(any(), any(), dimension) } answers {
                shipsByChunk[ChunkPos.asLong(firstArg(), secondArg())]
            }
        }

        fun addExtraShip(
            id: Long,
            cx: Int,
            cz: Int,
            x: Double,
            loaded: Boolean = true,
            sectionIndices: IntRange = 4..4,
            payloadBytes: () -> Int = { sectionPayloadBytes }
        ): ServerShip {
            val extra = mockk<ServerShip>(relaxed = true)
            every { extra.id } returns id
            every { extra.chunkClaimDimension } returns dimension
            every { extra.shipAABB } returns AABBi(0, 64, 0, 15, 79, 15)
            every { extra.worldAABB } returns AABBd(x, 64.0, 0.0, x + 16.0, 80.0, 16.0)
            every { extra.transform } answers {
                val t = mockk<ShipTransform>(relaxed = true)
                every { t.position } returns Vector3d(x, 64.0, 0.0)
                every { t.rotation } returns Quaterniond()
                every { t.scaling } returns Vector3d(1.0, 1.0, 1.0)
                every { t.positionInModel } returns Vector3d(0.0, 0.0, 0.0)
                t
            }
            every { extra.activeChunksSet.forEach(any()) } answers {
                firstArg<IntBinaryConsumer>().accept(cx, cz)
            }
            if (loaded) {
                val extraSection = mockSection({ false }, payloadBytes)
                val extraChunk = mockk<LevelChunk>(relaxed = true)
                every { extraChunk.pos } returns ChunkPos(cx, cz)
                every { extraChunk.getSection(any()) } answers {
                    if (firstArg<Int>() in sectionIndices) extraSection else airSection()
                }
                loadedChunksByPos[ChunkPos.asLong(cx, cz)] = extraChunk
            } else {
                loadedChunksByPos[ChunkPos.asLong(cx, cz)] = null
            }
            allShips.add(extra)
            shipsById[id] = extra
            shipsByChunk[ChunkPos.asLong(cx, cz)] = extra
            return extra
        }

        private fun airSection(): LevelChunkSection {
            val s = mockk<LevelChunkSection>()
            every { s.hasOnlyAir() } returns true
            return s
        }

        fun registerPlayer(target: ServerPlayer = player, viewDistance: Int = 512) {
            DistantShipServer.setRenderDistance(target, viewDistance, true, dimension)
        }

        var serverTickCount = 0

        fun tickN(count: Int) {
            repeat(count) {
                serverTickCount++
                DistantShipServer.tick(server)
            }
        }
    }

    @Test
    fun `empty replacement removes existing distant ship and stops transforms`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.sectionHasOnlyAir = true
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        val removals = sentPackets.filterIsInstance<PacketRemoveDistantShips>()
        assertEquals(1, removals.size)
        assertTrue(removals[0].shipIds.contentEquals(longArrayOf(h.shipId)))

        sentPackets.clear()
        h.posX = 260.0
        h.tickN(15)
        assertEquals(0, sentPackets.count { it is PacketDistantShipTransforms })
    }

    @Test
    fun `transient read failure retries without removing existing distant ship`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        // Trigger revision 1 when chunk is unloaded and disk read fails.
        sentPackets.clear()
        h.loadedChunk = null
        h.readFutureFactory = { CompletableFuture.failedFuture(RuntimeException("transient I/O failure")) }
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })
        assertEquals(0, sentPackets.count { it is PacketDistantShip })
        verify(exactly = 1) { (h.chunkMap as ChunkMapAccessor).callReadChunk(any()) }

        h.tickN(15)
        verify(exactly = 1) { (h.chunkMap as ChunkMapAccessor).callReadChunk(any()) }

        val recoveredChunk = mockk<LevelChunk>(relaxed = true)
        val recoveredSection = mockSection({ false }, { 128 })
        val air = mockk<LevelChunkSection>()
        every { air.hasOnlyAir() } returns true
        every { recoveredChunk.pos } returns ChunkPos(h.chunkX, h.chunkZ)
        every { recoveredChunk.getSection(any()) } answers {
            if (firstArg<Int>() == 4) recoveredSection else air
        }
        h.loadedChunk = recoveredChunk

        h.tickN(10)
        val updated = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(1, updated.size)
        assertEquals(1, updated[0].revision)
        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })
    }

    @Test
    fun `per-player byte budget throttles multi-ship bursts across ticks`() {
        val h = Harness()
        VSGameConfig.SERVER.DistantShips.maxKilobytesPerPlayerPerTick = 16
        VSGameConfig.SERVER.DistantShips.snapshotsPerPlayerPerTick = 8
        h.sectionPayloadBytes = 12 * 1024

        h.addExtraShip(102L, 1, 0, 220.0)
        h.addExtraShip(103L, 2, 0, 240.0)
        h.registerPlayer()

        h.tickN(10)
        assertEquals(listOf(101L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })

        sentPackets.clear()
        h.tickN(1)
        assertEquals(listOf(102L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })

        sentPackets.clear()
        h.tickN(1)
        assertEquals(listOf(103L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })

        val h2 = Harness()
        DistantShipServer.resetForTest()
        DistantShipServer.packetSender = { _, packet -> sentPackets.add(packet) }
        DistantShipServer.backgroundExecutor = Executor { it.run() }
        sentPackets.clear()
        VSGameConfig.SERVER.DistantShips.maxKilobytesPerPlayerPerTick = 16
        h2.sectionPayloadBytes = 40 * 1024
        h2.addExtraShip(104L, 1, 0, 250.0) { 2 * 1024 }
        h2.registerPlayer()

        h2.tickN(10)
        assertEquals(listOf(101L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })

        sentPackets.clear()
        h2.tickN(1)
        assertEquals(0, sentPackets.count { it is PacketDistantShip })
        h2.tickN(2)
        assertEquals(listOf(104L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })
    }

    @Test
    fun `last player leaving clears cached snapshots so returning players do not get stale revision 0`() {
        val h = Harness()
        h.registerPlayer(viewDistance = 512)
        h.tickN(10)
        val first = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(1, first.size)
        val firstPayload = first[0].snapshot

        h.activePlayers.clear()
        DistantShipServer.onPlayerDisconnect(h.player)
        h.tickN(1)

        h.sectionPayloadBytes = 512
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))

        sentPackets.clear()
        val playerB = mockk<ServerPlayer>(relaxed = true, moreInterfaces = arrayOf(PlayerKnownShipsDuck::class))
        val uuidB = UUID.randomUUID()
        every { playerB.uuid } returns uuidB
        every { playerB.id } returns 0
        every { playerB.x } returns 0.0
        every { playerB.y } returns 64.0
        every { playerB.z } returns 0.0
        every { playerB.serverLevel() } returns h.level
        every { (playerB as PlayerKnownShipsDuck).vs_getKnownShips() } returns LongOpenHashSet()
        h.activePlayers.add(playerB)
        h.registerPlayer(playerB, viewDistance = 512)
        h.tickN(10)

        val second = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(1, second.size)
        assertEquals(0, second[0].revision)
        assertFalse(firstPayload.contentEquals(second[0].snapshot))
    }

    @Test
    fun `ships well inside the load distance are not queried`() {
        val h = Harness()
        h.addExtraShip(401L, 50, 0, 10.0) // inside the excluded inner cube: core loads this ship
        h.addExtraShip(402L, 51, 0, 40.0) // straddles the inner cube's edge, so only part of it is in the shell
        h.registerPlayer()
        h.tickN(10)

        assertEquals(
            listOf(101L, 402L),
            sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId }.sorted()
        )
    }

    @Test
    fun `loaded ships only get a distant copy beyond the preload distance`() {
        val h = Harness()
        // Load distance 128 and fraction 0.75: copies of loaded ships start at 96 blocks.
        h.addExtraShip(501L, 52, 0, 60.0) // loaded, in the queried shell, inside the preload distance
        h.addExtraShip(502L, 53, 0, 110.0) // loaded, beyond the preload distance
        h.knownShips.add(501L)
        h.knownShips.add(502L)
        h.registerPlayer()
        h.tickN(10)

        assertEquals(
            listOf(101L, 502L),
            sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId }.sorted()
        )
    }

    @Test
    fun `maxRenderDistanceBlocks 0 follows view-distance with a 32 chunk minimum`() {
        val h = Harness()
        VSGameConfig.SERVER.DistantShips.maxRenderDistanceBlocks = 0
        h.addExtraShip(301L, 40, 0, 600.0) // beyond 32 chunks
        h.viewDistance = 10 // 160 blocks, raised to the 512-block minimum; ship 101 is at 200 blocks
        h.registerPlayer(viewDistance = 1024)
        h.tickN(10)
        assertEquals(listOf(101L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })

        sentPackets.clear()
        h.viewDistance = 40 // 640 blocks
        h.tickN(10)
        assertEquals(listOf(301L), sentPackets.filterIsInstance<PacketDistantShip>().map { it.shipId })
    }

    @Test
    fun `ships waiting on disk reads do not hold back loaded ships`() {
        val h = Harness()
        h.loadedChunk = null
        h.readFutureFactory = { CompletableFuture() }
        for (i in 1..18) {
            h.addExtraShip(200L + i, i, 0, 210.0 + i * 5.0, loaded = false)
        }
        h.addExtraShip(999L, 30, 0, 450.0, loaded = true)

        h.registerPlayer(viewDistance = 512)
        h.tickN(12)
        // The 18 unloaded ships are nearer, so they come first, but their reads never finish.
        verify(atMost = 8) { (h.chunkMap as ChunkMapAccessor).callReadChunk(any()) }
        val sent = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(listOf(999L), sent.map { it.shipId })
    }

    private fun sectionCount(payload: ByteArray): Int {
        val buf = FriendlyByteBuf(Unpooled.wrappedBuffer(payload))
        buf.readVarInt() // format
        return buf.readVarInt()
    }

    @Test
    fun `a block change sends only the changed sections`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.sectionPayloadBytes = 300
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        assertEquals(0, sentPackets.count { it is PacketDistantShip })
        val updates = sentPackets.filterIsInstance<PacketDistantShipSections>()
        assertEquals(1, updates.size)
        assertEquals(0, updates[0].baseRevision)
        assertEquals(1, updates[0].revision)
        assertEquals(1, sectionCount(updates[0].sections))
        assertEquals(0, updates[0].removedSections.size)
    }

    @Test
    fun `a block change that leaves the sections the same sends no section data`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)

        sentPackets.clear()
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        assertEquals(0, sentPackets.count { it is PacketDistantShip })
        val updates = sentPackets.filterIsInstance<PacketDistantShipSections>()
        assertEquals(1, updates.size)
        assertEquals(0, sectionCount(updates[0].sections))
    }

    @Test
    fun `big ships are sent in parts paced by the byte budget`() {
        val h = Harness()
        h.hasShipAABB = false // only the big ship below
        VSGameConfig.SERVER.DistantShips.maxKilobytesPerPlayerPerTick = 256
        h.addExtraShip(301L, 3, 0, 220.0, sectionIndices = 3..5) { 200 * 1024 }
        h.registerPlayer()

        h.tickN(10)
        val start = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(listOf(301L), start.map { it.shipId })
        assertEquals(2, start[0].remainingParts)
        assertEquals(1, sectionCount(start[0].snapshot))

        for (expected in 1..2) {
            sentPackets.clear()
            h.tickN(1)
            val parts = sentPackets.filterIsInstance<PacketDistantShipSections>()
            assertEquals(1, parts.size, "part $expected")
            assertEquals(parts[0].baseRevision, parts[0].revision)
            assertEquals(1, sectionCount(parts[0].sections))
        }

        sentPackets.clear()
        h.tickN(5)
        assertEquals(0, sentPackets.count { it is PacketDistantShip || it is PacketDistantShipSections })
    }

    @Test
    fun `clear cancels in-flight disk reads and resets server state`() {
        val h = Harness()
        h.loadedChunk = null
        val pendingRead = CompletableFuture<Optional<CompoundTag>>()
        h.readFutureFactory = { pendingRead }
        h.registerPlayer()
        h.tickN(10)
        assertFalse(pendingRead.isDone)

        DistantShipServer.clear()
        pendingRead.complete(Optional.empty())
        sentPackets.clear()
        h.tickN(5)
        assertTrue(sentPackets.isEmpty())
    }

    @Test
    fun `toggling renderDistantShips off and on within one tick resends distant ships`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        DistantShipServer.setRenderDistance(h.player, 512, false, h.dimension)
        DistantShipServer.setRenderDistance(h.player, 512, true, h.dimension)
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })
    }

    @Test
    fun `block edit during in-flight disk read aborts stale snapshot and keeps dirtySections`() {
        val h = Harness()
        VSGameConfig.SERVER.DistantShips.blockUpdateDelayTicks = 5
        val savedChunk = h.loadedChunk
        h.loadedChunk = null
        val pendingRead = CompletableFuture<Optional<CompoundTag>>()
        h.readFutureFactory = { pendingRead }
        h.registerPlayer()
        h.tickN(10)
        assertTrue(sentPackets.isEmpty())

        h.sectionPayloadBytes = 512
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        pendingRead.complete(Optional.empty())
        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })

        h.loadedChunk = savedChunk
        h.tickN(10)
        val sent = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(1, sent.size)
        assertEquals(0, sent[0].revision)
        assertEquals(1, sectionCount(sent[0].snapshot))
        val updates = sentPackets.filterIsInstance<PacketDistantShipSections>()
        assertEquals(listOf(1), updates.map { it.revision })
        assertEquals(0, sectionCount(updates[0].sections))
    }

    @Test
    fun `onShipDimensionChanged drops old snapshot and stops old-dimension transforms`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        every { h.ship.chunkClaimDimension } returns "minecraft:dimension:minecraft:the_nether"
        DistantShipServer.onShipDimensionChanged(h.shipId)
        val removals = sentPackets.filterIsInstance<PacketRemoveDistantShips>()
        assertEquals(1, removals.size)
        assertEquals(listOf(h.shipId), removals[0].shipIds.toList())
        h.posX = 300.0
        sentPackets.clear()
        h.tickN(1)
        assertEquals(0, sentPackets.count { it is PacketDistantShipTransforms })
    }

    @Test
    fun `idle snapshot eviction clears dirtySections without FastUtil out of bounds error`() {
        val h = Harness()
        VSGameConfig.SERVER.DistantShips.blockUpdateDelayTicks = 2000
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        h.posX = 2000.0
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(1400)

        sentPackets.clear()
        h.posX = 200.0
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })
    }

    @Test
    fun `viewDistance within shipLoadDistance sends no distant ships and removes sent ones`() {
        val loadDistance = VSCoreConfig.SERVER.shipLoadDistance
        val loadDistanceInt = loadDistance.toInt()
        val h = Harness()
        h.posX = loadDistance
        h.registerPlayer(viewDistance = loadDistanceInt)
        h.tickN(10)
        assertEquals(0, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.posX = loadDistance + 80.0
        h.registerPlayer(viewDistance = loadDistanceInt + 256)
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.registerPlayer(viewDistance = loadDistanceInt)
        h.tickN(10)
        val removals = sentPackets.filterIsInstance<PacketRemoveDistantShips>()
        assertEquals(1, removals.size)
        assertTrue(removals[0].shipIds.contentEquals(longArrayOf(h.shipId)))
    }
}
