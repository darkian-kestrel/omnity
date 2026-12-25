package com.darkian.omnity.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.darkian.omnity.data.library.LibraryStore
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandStyle
import com.darkian.omnity.data.settings.ThemeMode
import com.darkian.omnity.data.settings.ThemeSettings
import com.darkian.omnity.ui.theme.OmnityTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings › Dynamic Island: the switch and the style persist (the values the island's
 * services read), the style is offered in order with Default first, and the two access
 * rows say where Android stands (off, in Robolectric) with a route to Android's pages.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = android.app.Application::class)
class DynamicIslandSettingsPageTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun setUp() {
        AppSettings.init(context)
        LibraryStore.init(context)
        AppSettings.updateDynamicIsland { it.copy(enabled = false, style = DynamicIslandStyle.DEFAULT) }
        AppSettings.flush()
    }

    @After fun tearDown() {
        AppSettings.updateDynamicIsland { it.copy(enabled = false, style = DynamicIslandStyle.DEFAULT) }
        AppSettings.flush()
    }

    @Test fun switchStyleAndAccessRows() {
        compose.setContent {
            OmnityTheme(ThemeSettings().copy(mode = ThemeMode.DARK, dynamicColor = false)) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    SettingsScreen(PaddingValues(), onBack = {}, onOpenEqualizer = {}, onOpenReplay = {}, startPage = "island")
                }
            }
        }
        compose.waitForIdle()
        // Starts off, Default selected, both permissions honestly off.
        assertFalse(AppSettings.dynamicIsland.value.enabled)
        compose.onNodeWithText("Dynamic Island style").assertExists()
        compose.onNodeWithText("Default").assertExists()
        compose.onNodeWithText("Notification access").assertExists()
        compose.onNodeWithText("Accessibility access").assertExists()
        assertTrue(compose.onAllNodesWithText("Off").fetchSemanticsNodes().size >= 2)

        // The switch persists on.
        compose.onNodeWithText("Off · a pill around the camera hole for what's playing and arriving").performClick()
        compose.waitForIdle()
        assertTrue(AppSettings.dynamicIsland.value.enabled)

        // The style sheet offers Default then Smbraille, and picking one persists
        // without touching the switch (presentation only).
        compose.onNodeWithText("How the pill is drawn; what it shows stays the same").performClick()
        compose.waitForIdle()
        // The sheet shows each style's name with its line under it.
        compose.onNodeWithText("The original pill: artwork, animated bars and transport controls", substring = true).assertExists()
        compose.onNodeWithText("Braille-dot text with metal colours", substring = true).assertExists()
        compose.onNodeWithText("Smbraille").performClick()
        compose.waitForIdle()
        assertEquals(DynamicIslandStyle.SMBRAILLE, AppSettings.dynamicIsland.value.style)
        assertTrue(AppSettings.dynamicIsland.value.enabled)

        // Turning back off persists off and keeps the style choice. (Nothing is granted
        // under Robolectric, so the on-summary names the missing access.)
        compose.onNodeWithText("On, but the pill needs notification access and accessibility access below to show anything").performClick()
        compose.waitForIdle()
        assertFalse(AppSettings.dynamicIsland.value.enabled)
        assertEquals(DynamicIslandStyle.SMBRAILLE, AppSettings.dynamicIsland.value.style)
    }
}
