package com.darkian.omnity.dynamicisland

import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandSettings
import com.darkian.omnity.data.settings.DynamicIslandStyle
import com.darkian.omnity.data.settings.SettingsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The island's settings: off and Default until chosen, kept across restarts, tolerant of old saves. */
class DynamicIslandSettingsTest {

    @Test fun startsOffWithTheDefaultStyleFirst() {
        val fresh = DynamicIslandSettings()
        assertFalse(fresh.enabled)
        assertEquals(DynamicIslandStyle.DEFAULT, fresh.style)
        // The order Settings offers them in: Default (upstream's pill) first, then Smbraille.
        assertEquals(
            listOf(DynamicIslandStyle.DEFAULT, DynamicIslandStyle.SMBRAILLE),
            DynamicIslandStyle.entries,
        )
    }

    @Test fun theChoiceRoundTripsThroughTheSavedDocument() {
        val state = SettingsState(
            dynamicIsland = DynamicIslandSettings(enabled = true, style = DynamicIslandStyle.SMBRAILLE),
        )
        val saved = AppSettings.json.encodeToString(SettingsState.serializer(), state)
        val back = AppSettings.json.decodeFromString(SettingsState.serializer(), saved)
        assertEquals(state.dynamicIsland, back.dynamicIsland)
        assertEquals(true, back.dynamicIsland.enabled)
        assertEquals(DynamicIslandStyle.SMBRAILLE, back.dynamicIsland.style)
    }

    @Test fun settingsSavedBeforeTheIslandExistedReadBackOffAndDefault() {
        // A document with no island in it (every install before 1.11.0) keeps working.
        val back = AppSettings.json.decodeFromString(SettingsState.serializer(), "{}")
        assertEquals(DynamicIslandSettings(), back.dynamicIsland)
    }

    @Test fun aStyleFromAnotherVersionFallsBackToDefaultInsteadOfFailing() {
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            """{"dynamicIsland":{"enabled":true,"style":"SOME_FUTURE_STYLE"}}""",
        )
        assertEquals(true, back.dynamicIsland.enabled)
        assertEquals(DynamicIslandStyle.DEFAULT, back.dynamicIsland.style)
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
        assertEquals(DynamicIslandStyle.DEFAULT.name, DynamicIslandStyle.entries.first().name)
    }
}
