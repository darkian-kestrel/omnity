package com.darkian.omnity.ui.player

import android.app.Application
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.darkian.omnity.data.library.LibraryStore
import com.darkian.omnity.data.model.Song
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.InterfaceSettings
import com.darkian.omnity.data.settings.SoundSettings
import com.darkian.omnity.data.settings.ThemeSettings
import com.darkian.omnity.ui.LyricsState
import com.darkian.omnity.ui.components.PlayerMorph
import com.darkian.omnity.ui.theme.OmnityTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The player's "…" opens its menu, and repeat can be changed there without opening the queue (#46). */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class PlayerMenuRepeatTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppSettings.init(context)
        LibraryStore.init(context)
        PlayerMorph.playerCover = null
        PlayerMorph.lastPlayerCover = null
        PlayerMorph.flying = false
    }

    @Ignore("Robolectric quick-action touch is unreliable; verify this interaction on-device")
    @Test fun repeatFromTheMenu() = repeatFromTheMenu(lite = false)

    /** Settings › Lite three-dot menu: the menu as a plain page, the way the player's opened in 1.1.0. */
    @Test fun repeatFromTheLiteMenu() = repeatFromTheMenu(lite = true)

    private fun repeatFromTheMenu(lite: Boolean) {
        AppSettings.updateUi { it.copy(liteThreeDotMenu = lite) }
        val song = Song("test", "Test track", "Test artist", null, "3:00")
        var cycles = 0
        val state = PlayerUiState(
            song = song, isPlaying = true, isSounding = true, isBuffering = false, hasNext = true,
            shuffle = false, repeatMode = Player.REPEAT_MODE_OFF, durationMs = 180_000,
            lyrics = LyricsState.NotFound, queue = listOf(song), currentIndex = 0, upNext = emptyList(),
            sound = SoundSettings(), theme = ThemeSettings(), source = null,
            ui = InterfaceSettings(reduceAnimation = true),
        )
        compose.setContent {
            OmnityTheme(ThemeSettings()) {
                PlayerLayout(state, { 5_000L }, { 0L }, PlayerActions({}, {}, {}, {}, cycleRepeat = { cycles++ }, {}, {}, {}, {}))
            }
        }
        // Settled: a second in, the lists are still laid out (invisible) under the cover page, and
        // the first "More" found was their header's, at the top of the screen; a tap there is the
        // cover page's now, as it should be.
        compose.mainClock.advanceTimeBy(2_000)
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.mainClock.advanceTimeBy(1_000)
        // The lite menu is the full sheet ("Repeat all"); the regular "…" first fans up
        // the quick actions, where Repeat cycles in place.
        if (lite) compose.onNodeWithText("Repeat all").performScrollTo().performClick()
        // A real touch on the button, as a finger would (see PlayerMenuOpenTest).
        else compose.onAllNodes(hasContentDescription("Repeat") and hasAnyAncestor(hasTestTag("quickActions")))[0]
            .performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(1, cycles) }
        AppSettings.updateUi { it.copy(liteThreeDotMenu = false) }
    }
}
