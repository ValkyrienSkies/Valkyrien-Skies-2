package org.valkyrienskies.mod.common.distant

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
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
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.lighting.LayerLightEventListener
import net.minecraft.world.level.lighting.LevelLightEngine
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.primitives.AABBd
import org.joml.primitives.AABBi
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.core.api.util.functions.IntBinaryConsumer
import org.valkyrienskies.core.impl.networking.simple.SimplePacket
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider
import org.valkyrienskies.mod.common.VS2ChunkAllocator
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.networking.PacketDistantShip
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips
import org.valkyrienskies.mod.common.util.DimensionIdProvider
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture

class DistantShipServerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val sentPackets = mutableListOf<SimplePacket>()
    private var prevEnabled = true
    private var prevMaxSnapshotKb = 4096
    private var prevBlockUpdateDelay = 40
    private var prevTransformInterval = 4
    private var prevSnapshotsPerTick = 2

    @BeforeEach
    fun setUp() {
        sentPackets.clear()
        val cfg = VSGameConfig.SERVER.DistantShips
        prevEnabled = cfg.enabled
        prevMaxSnapshotKb = cfg.maxSnapshotKilobytes
        prevBlockUpdateDelay = cfg.blockUpdateDelayTicks
        prevTransformInterval = cfg.transformUpdateIntervalTicks
        prevSnapshotsPerTick = cfg.snapshotsPerPlayerPerTick

        cfg.enabled = true
        cfg.maxSnapshotKilobytes = 16
        cfg.blockUpdateDelayTicks = 1
        cfg.transformUpdateIntervalTicks = 1
        cfg.snapshotsPerPlayerPerTick = 4

        DistantShipServer.resetForTest()
        DistantShipServer.packetSender = { _, packet -> sentPackets.add(packet) }
        mockkObject(VS2ChunkAllocator)
        every { VS2ChunkAllocator.isChunkInShipyardCompanion(any(), any()) } returns true
    }

    @AfterEach
    fun tearDown() {
        DistantShipServer.resetForTest()
        val cfg = VSGameConfig.SERVER.DistantShips
        cfg.enabled = prevEnabled
        cfg.maxSnapshotKilobytes = prevMaxSnapshotKb
        cfg.blockUpdateDelayTicks = prevBlockUpdateDelay
        cfg.transformUpdateIntervalTicks = prevTransformInterval
        cfg.snapshotsPerPlayerPerTick = prevSnapshotsPerTick
        unmockkAll()
    }

    private class Harness {
        val dimension = "minecraft:dimension:minecraft:overworld"
        val shipId = 101L
        val chunkX = 0
        val chunkZ = 0
        val uuid: UUID = UUID.randomUUID()

        var posX = 200.0
        var hasShipAABB = true
        var loadedChunk: LevelChunk?
        var readFutureFactory: () -> CompletableFuture<Optional<CompoundTag>> = {
            CompletableFuture.completedFuture(Optional.empty())
        }
        var sectionHasOnlyAir = false
        var sectionPayloadBytes = 256

        val shipWorld = mockk<VsiServerShipWorld>(relaxed = true)
        val server = mockk<MinecraftServer>(relaxed = true, moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
        val level = mockk<ServerLevel>(relaxed = true, moreInterfaces = arrayOf(DimensionIdProvider::class))
        val chunkSource = mockk<ServerChunkCache>(relaxed = true)
        val chunkMap = mockk<ChunkMap>(relaxed = true)
        val player = mockk<ServerPlayer>(relaxed = true, moreInterfaces = arrayOf(PlayerKnownShipsDuck::class))
        val ship = mockk<ServerShip>(relaxed = true)
        val lightEngine = mockk<LevelLightEngine>(relaxed = true)
        val emptyLightListener = mockk<LayerLightEventListener>(relaxed = true)

        init {
            val section = mockk<LevelChunkSection>()
            every { section.hasOnlyAir() } answers { sectionHasOnlyAir }
            every { section.write(any()) } answers {
                firstArg<FriendlyByteBuf>().writeBytes(ByteArray(sectionPayloadBytes))
            }

            val chunk = mockk<LevelChunk>(relaxed = true)
            every { chunk.pos } returns ChunkPos(chunkX, chunkZ)
            every { chunk.getSection(any()) } answers {
                val idx = firstArg<Int>()
                if (idx == 4) section else airSection()
            }
            loadedChunk = chunk

            every { (level as DimensionIdProvider).dimensionId } returns dimension
            every { level.server } returns server
            every { level.minSection } returns 0
            every { level.maxSection } returns 16
            every { level.minBuildHeight } returns 0
            every { level.maxBuildHeight } returns 256
            every { level.getSectionIndexFromSectionY(any()) } answers { firstArg<Int>() }
            every { (level as Level).chunkSource } returns chunkSource
            ServerLevel::class.java.getDeclaredField("chunkSource").apply { isAccessible = true }.set(level, chunkSource)
            every { level.lightEngine } returns lightEngine
            every { lightEngine.getLayerListener(any<LightLayer>()) } returns emptyLightListener
            every { emptyLightListener.getDataLayerData(any()) } returns null

            ServerChunkCache::class.java.getDeclaredField("chunkMap").apply { isAccessible = true }.set(chunkSource, chunkMap)
            every { chunkSource.getChunkNow(chunkX, chunkZ) } answers { loadedChunk }
            every { chunkMap.read(any()) } answers { readFutureFactory() }

            every { (server as IShipObjectWorldServerProvider).shipObjectWorld } returns shipWorld
            every { server.execute(any()) } answers { firstArg<Runnable>().run() }
            val playerList = mockk<PlayerList>(relaxed = true)
            every { server.playerList } returns playerList
            every { playerList.players } returns listOf(player)
            every { playerList.getPlayer(uuid) } returns player

            every { player.uuid } returns uuid
            every { player.id } returns 0
            every { player.x } returns 0.0
            every { player.y } returns 64.0
            every { player.z } returns 0.0
            every { player.serverLevel() } returns level
            every { (player as PlayerKnownShipsDuck).vs_getKnownShips() } returns LongOpenHashSet()

            every { ship.id } returns shipId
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

            every { shipWorld.allShips.getIntersecting(any(), dimension) } answers {
                if (hasShipAABB) listOf(ship) else emptyList()
            }
            every { shipWorld.allShips.getById(shipId) } returns ship
            every { shipWorld.allShips.getByChunkPos(chunkX, chunkZ, dimension) } returns ship
        }

        private fun airSection(): LevelChunkSection {
            val s = mockk<LevelChunkSection>()
            every { s.hasOnlyAir() } returns true
            return s
        }

        fun registerPlayer(blocks: Int = 512) {
            DistantShipServer.setRenderDistance(player, blocks, dimension)
        }

        fun tickN(count: Int) {
            repeat(count) {
                DistantShipServer.tick(server)
            }
        }
    }

    @Test
    fun `oversized replacement removes existing distant ship and stops transforms`() {
        val h = Harness()
        h.registerPlayer()

        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })
        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })

        sentPackets.clear()
        h.sectionPayloadBytes = 32 * 1024
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        val removals = sentPackets.filterIsInstance<PacketRemoveDistantShips>()
        assertEquals(1, removals.size)
        assertTrue(removals[0].shipIds.contentEquals(longArrayOf(h.shipId)))
        assertEquals(0, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.posX = 250.0
        h.tickN(25)
        assertEquals(0, sentPackets.count { it is PacketDistantShipTransforms })
        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })
        assertEquals(0, sentPackets.count { it is PacketDistantShip })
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
    fun `never sent oversized ship sends neither snapshot nor removal`() {
        val h = Harness()
        h.sectionPayloadBytes = 32 * 1024
        h.registerPlayer()
        h.tickN(20)

        assertEquals(0, sentPackets.size)
    }

    @Test
    fun `transient read failure retries without removing existing distant ship`() {
        val h = Harness()
        h.registerPlayer()
        h.tickN(10)
        assertEquals(1, sentPackets.count { it is PacketDistantShip })

        sentPackets.clear()
        h.loadedChunk = null
        h.readFutureFactory = { CompletableFuture.failedFuture(RuntimeException("transient I/O failure")) }
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(2)

        assertEquals(0, sentPackets.count { it is PacketRemoveDistantShips })
        assertEquals(0, sentPackets.count { it is PacketDistantShip })
        verify(exactly = 1) { h.chunkMap.read(any()) }

        h.tickN(15)
        verify(exactly = 1) { h.chunkMap.read(any()) }

        val recoveredChunk = mockk<LevelChunk>(relaxed = true)
        val recoveredSection = mockk<LevelChunkSection>()
        every { recoveredSection.hasOnlyAir() } returns false
        every { recoveredSection.write(any()) } answers {
            firstArg<FriendlyByteBuf>().writeBytes(ByteArray(128))
        }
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
    fun `shrinking a previously oversized ship clears unavailable state and sends snapshot`() {
        val h = Harness()
        h.sectionPayloadBytes = 32 * 1024
        h.registerPlayer()
        h.tickN(10)
        assertEquals(0, sentPackets.size)

        h.sectionPayloadBytes = 256
        DistantShipServer.onBlockChanged(h.level, BlockPos(4, 68, 4))
        h.tickN(12)

        val packets = sentPackets.filterIsInstance<PacketDistantShip>()
        assertEquals(1, packets.size)
        assertEquals(1, packets[0].revision)
    }
}
