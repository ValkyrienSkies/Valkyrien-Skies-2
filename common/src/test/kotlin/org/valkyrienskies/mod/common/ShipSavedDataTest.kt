package org.valkyrienskies.mod.common

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import net.minecraft.nbt.CompoundTag
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.VsiCore
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.core.internal.world.VsiPipeline
import org.valkyrienskies.mod.common.util.SplittingDisablerAttachment

class ShipSavedDataTest {
    @Test
    fun failedLoadIsNotSavedDuringServerShutdown() {
        val core = mockk<VsiCore>()
        every { core.newPipeline(any<ByteArray>()) } throws IllegalStateException("failed load")
        mockkStatic(::vsCore) {
            every { vsCore } returns core
            val failed = ShipSavedData.load(CompoundTag().apply { putByteArray("vs_pipeline", byteArrayOf(1)) })
            assertNotNull(failed.loadingException)
            assertFalse(failed.isDirty)
        }
    }

    @Test
    fun legacySplitDefaultsAreResetOnceEvenForUnloadedShips() {
        val core = mockk<VsiCore>()
        val pipeline = mockk<VsiPipeline>()
        val ship = mockk<VsiServerShip>()
        val bytes = byteArrayOf(1, 2, 3)
        every { core.newPipeline(bytes) } returns pipeline
        every { core.serializePipeline(pipeline) } returns bytes
        every { pipeline.shipWorld.allShips.iterator() } answers { arrayListOf(ship).iterator() }
        every { ship.setAttachmentBeforeLoad(any<SplittingDisablerAttachment>()) } returns SplittingDisablerAttachment(false)

        mockkStatic(::vsCore) {
            every { vsCore } returns core
            val old = CompoundTag().apply { putByteArray("vs_pipeline", bytes) }
            val migrated = ShipSavedData.load(old)
            assertNull(migrated.loadingException)
            assertTrue(migrated.isDirty)
            val saved = migrated.save(CompoundTag())
            assertNull(ShipSavedData.load(saved).loadingException)
            verify(exactly = 1) { ship.setAttachmentBeforeLoad(SplittingDisablerAttachment(true)) }
        }
    }
}
