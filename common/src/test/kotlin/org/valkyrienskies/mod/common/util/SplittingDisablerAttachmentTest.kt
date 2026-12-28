package org.valkyrienskies.mod.common.util

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SplittingDisablerAttachmentTest {
    @Test
    fun disabledShipIsAvailableToTools() {
        val settings = SplittingDisablerAttachment(false)
        assertFalse(settings.canSplit())
        assertFalse(settings.isBusy)
        settings.hold().use {
            assertTrue(settings.isBusy)
        }
        assertFalse(settings.canSplit())
        assertFalse(settings.isBusy)
    }

    @Test
    fun overlappingHoldsReleaseIndependently() {
        val settings = SplittingDisablerAttachment(true)
        val first = settings.hold()
        val second = settings.hold()
        first.close()
        first.close()
        assertFalse(settings.canSplit())
        assertTrue(settings.isBusy)
        second.close()
        assertTrue(settings.canSplit())
        assertFalse(settings.isBusy)
    }

    @Test
    fun settingChangesSurviveFailedAndCompletedOperations() {
        val settings = SplittingDisablerAttachment(true)
        assertThrows<IllegalStateException> {
            settings.hold().use {
                settings.disableSplitting()
                error("assembly failed")
            }
        }
        assertFalse(settings.isBusy)
        assertFalse(settings.canSplit())
        settings.hold().use {
            settings.enableSplitting()
            assertFalse(settings.canSplit())
        }
        assertTrue(settings.canSplit())
    }

    @Test
    fun pendingContraptionCheckSurvivesReloadWithoutPersistingAHold() {
        val mapper = jacksonObjectMapper()
            .setVisibility(PropertyAccessor.ALL, Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, Visibility.ANY)
        val settings = SplittingDisablerAttachment(true)
        val json = settings.hold().use {
            settings.requestRecheck()
            settings.requestRecheck()
            mapper.writeValueAsString(settings)
        }
        val restored = mapper.readValue<SplittingDisablerAttachment>(json)
        assertTrue(restored.canSplit())
        assertTrue(restored.recheckOnLoad)
        restored.completeRecheck()
        assertFalse(restored.recheckOnLoad)
        assertEquals(mapper.readTree("""{"splitt":true}"""), mapper.readTree(mapper.writeValueAsString(restored)))
    }

    @Test
    fun deliberateLocksCancelPendingContraptionChecks() {
        val settings = SplittingDisablerAttachment(true)
        settings.requestRecheck()
        settings.disableSplitting()
        assertFalse(settings.recheckOnLoad)
        settings.requestRecheck()
        settings.enableSplitting()
        assertFalse(settings.recheckOnLoad)
    }

    @Test
    fun legacySavesKeepOnlyTheSetting() {
        val mapper = jacksonObjectMapper()
            .setVisibility(PropertyAccessor.ALL, Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, Visibility.ANY)
        for (enabled in listOf(false, true)) {
            val json = """{"splitt":$enabled}"""
            val settings = mapper.readValue<SplittingDisablerAttachment>(json)
            val anchor = settings.retainOnSplit(BlockPos.ZERO)
            settings.hold().use {
                val saved = mapper.writeValueAsString(settings)
                assertEquals(mapper.readTree(json), mapper.readTree(saved))
                val restored = mapper.readValue<SplittingDisablerAttachment>(saved)
                assertFalse(restored.isBusy)
                assertEquals(null, restored.retainedBlock)
                assertEquals(enabled, restored.canSplit())
            }
            anchor.close()
        }
    }
}
