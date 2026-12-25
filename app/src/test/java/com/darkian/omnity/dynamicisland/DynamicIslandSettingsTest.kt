package com.darkian.omnity.dynamicisland

import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandSettings
import com.darkian.omnity.data.settings.SettingsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The island's settings: off until chosen, kept across restarts, tolerant of old saves. */
class DynamicIslandSettingsTest {

    @Test fun startsOff() {
        val fresh = DynamicIslandSettings()
        assertFalse(fresh.enabled)
    }

    @Test fun theChoiceRoundTripsThroughTheSavedDocument() {
        val state = SettingsState(
            dynamicIsland = DynamicIslandSettings(enabled = true),
        )
        val saved = AppSettings.json.encodeToString(SettingsState.serializer(), state)
        val back = AppSettings.json.decodeFromString(SettingsState.serializer(), saved)
        assertEquals(state.dynamicIsland, back.dynamicIsland)
        assertTrue(back.dynamicIsland.enabled)
    }

    @Test fun settingsSavedBeforeTheIslandExistedReadBackOffAndDefault() {
        // A document with no island in it (every install before 1.11.0) keeps working.
        val back = AppSettings.json.decodeFromString(SettingsState.serializer(), "{}")
        assertEquals(DynamicIslandSettings(), back.dynamicIsland)
    }

    @Test fun aRemovedStyleFieldFromAnOldSaveIsIgnoredNotFatal() {
        // v1.11.5 removed the second pill style: saves carrying the old field
        // (any value, known or unknown) still decode, keeping every other choice.
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            """{"dynamicIsland":{"enabled":true,"style":"SOME_FUTURE_STYLE","theme":"ocean"}}""",
        )
        assertTrue(back.dynamicIsland.enabled)
        assertEquals("ocean", back.dynamicIsland.theme)
    }

    @Test fun theStateSerializerIsThePersistedOne() {
        // Guards against testing a copy: the flow the island reads is this document's field.
        val encoded = AppSettings.json.encodeToString(
            SettingsState.serializer(),
            SettingsState(dynamicIsland = DynamicIslandSettings(enabled = true)),
        )
        assertEquals(
            DynamicIslandSettings(enabled = true),
            AppSettings.json.decodeFromString(SettingsState.serializer(), encoded).dynamicIsland,
        )
    }
}
