package org.valkyrienskies.mod.common.util

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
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
    fun legacySavesKeepOnlyTheSetting() {
        val mapper = jacksonObjectMapper()
            .setVisibility(PropertyAccessor.ALL, Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, Visibility.ANY)
        for (enabled in listOf(false, true)) {
            val json = """{"splitt":$enabled}"""
            val settings = mapper.readValue<SplittingDisablerAttachment>(json)
            settings.hold().use {
                val saved = mapper.writeValueAsString(settings)
                assertEquals(mapper.readTree(json), mapper.readTree(saved))
                val restored = mapper.readValue<SplittingDisablerAttachment>(saved)
                assertFalse(restored.isBusy)
                assertEquals(enabled, restored.canSplit())
            }
        }
    }
}
