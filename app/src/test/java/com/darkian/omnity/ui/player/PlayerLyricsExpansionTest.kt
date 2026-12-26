package com.darkian.omnity.ui.player

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.test.FakeImageLoaderEngine
import com.darkian.omnity.data.library.LibraryStore
import com.darkian.omnity.data.lyrics.LyricLine
import com.darkian.omnity.data.lyrics.LyricWord
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.model.Song
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.InterfaceSettings
import com.darkian.omnity.data.settings.PlayerStyle
import com.darkian.omnity.data.settings.SoundSettings
import com.darkian.omnity.data.settings.ThemeSettings
import com.darkian.omnity.ui.LyricsState
import com.darkian.omnity.ui.components.PlayerMorph
import com.darkian.omnity.ui.theme.OmnityTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.11.6 Task 3: the FULL-SCREEN player's Pane.LYRICS expansion in
 * `PlayerLayout` (PlayerScreen.kt, reusing `LyricsView`) unfolds downward
 * from the song/artist header while the header and playback controls stay
 * visible, unobscured and tappable. (The Dynamic Island's own lyrics live in
 * ContentBinder/IslandLyrics and are not what is exercised here.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class PlayerLyricsExpansionTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppSettings.init(context)
        LibraryStore.init(context)
        PlayerMorph.playerCover = null
        PlayerMorph.lastPlayerCover = null
        PlayerMorph.flying = false
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components {
            add(FakeImageLoaderEngine.Builder().default(BitmapDrawable(context.resources, bitmap).asImage()).build())
        }.coroutineContext(Dispatchers.Unconfined).build())
    }

    private fun line(start: Long, text: String) = LyricLine(
        start, start + 4_000, text,
        listOf(LyricWord(text, start, start + 4_000)), false,
    )

    @Test fun revealGrowsDownwardFromTheHeader() {
        assertEquals(0f, PlayerLyricsExpansion.revealHeightPx(0f, 1_000f), 0.001f)
        assertEquals(500f, PlayerLyricsExpansion.revealHeightPx(0.5f, 1_000f), 0.001f)
        assertEquals(1_000f, PlayerLyricsExpansion.revealHeightPx(1f, 1_000f), 0.001f)
        assertEquals(1_000f, PlayerLyricsExpansion.revealHeightPx(1.5f, 1_000f), 0.001f)
        assertEquals(0f, PlayerLyricsExpansion.revealHeightPx(0.5f, -100f), 0.001f)
    }

    @Test fun viewportIsCappedByThePaneBelowTheHeader() {
        assertEquals(680f, PlayerLyricsExpansion.lyricsViewportHeightDp(800f, 120f), 0.001f)
        assertEquals(336f, PlayerLyricsExpansion.lyricsViewportHeightDp(400f, 64f), 0.001f)
        assertEquals(0f, PlayerLyricsExpansion.lyricsViewportHeightDp(100f, 120f), 0.001f)
    }

    @Test
    fun lyricsExpandBelowHeaderWithControlsVisibleAndTappable() {
        val song = Song("test", "Test track", "Test artist", "https://covers.invalid/test.jpg", "3:00")
        val lyrics = LyricsState.Found(
            Lyrics.Synced(
                listOf(
                    line(0, "First lyric line"),
                    line(10_000, "Second lyric line"),
                    line(20_000, "Third lyric line"),
                ),
                "test-source",
            ),
        )
        var toggled = 0
        val state = PlayerUiState(
            song = song, isPlaying = true, isSounding = true, isBuffering = false, hasNext = true,
            shuffle = false, repeatMode = Player.REPEAT_MODE_OFF, durationMs = 180_000,
            lyrics = lyrics, queue = listOf(song), currentIndex = 0, upNext = emptyList(),
            sound = SoundSettings(), theme = ThemeSettings(), source = null,
            // Lyrics focus off: controls stay put while the pane settles.
            ui = InterfaceSettings(playerStyle = PlayerStyle.CLASSIC, reduceAnimation = false, lyricsFocus = false),
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OmnityTheme(ThemeSettings()) {
                PlayerLayout(
                    state, { 5_000L }, { 60_000L },
                    PlayerActions(
                        togglePlay = { toggled++ },
                        next = {}, previous = {}, toggleShuffle = {}, cycleRepeat = {},
                        seekTo = {}, playIndex = {}, removeIndex = {}, collapse = {},
                    ),
                )
            }
        }
        compose.mainClock.advanceTimeBy(32)
        // Open the lyrics expansion from the cover (the Lyrics pill button).
        compose.onNodeWithContentDescription("Lyrics").performClick()
        compose.mainClock.advanceTimeBy(900)

        // The header identity and the lyrics are both on screen, header first.
        // (The cover page's own title row is still in the tree under the lists,
        // so pick the title node that sits above the first lyric line.)
        compose.onNodeWithText("First lyric line").assertIsDisplayed()
        val lyricTop0 = compose.onNodeWithText("First lyric line").fetchSemanticsNode().boundsInRoot.top
        val titleNodes = compose.onAllNodesWithText("Test track").fetchSemanticsNodes()
        val headerIndex = titleNodes.indexOfFirst { it.boundsInRoot.bottom <= lyricTop0 + 1f }
        assertTrue("a displayed header title above the lyrics exists (nodes=$titleNodes)", headerIndex >= 0)
        compose.onAllNodesWithText("Test track")[headerIndex].assertIsDisplayed()

        // Controls remain visible AND tappable while expanded: Pause fires.
        val pause = compose.onAllNodesWithContentDescription("Pause").onLast()
        pause.assertIsDisplayed()
        val pauseTop = pause.fetchSemanticsNode().boundsInRoot.top
        val lyricBounds = compose.onNodeWithText("First lyric line").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "lyrics must not overlap the controls (lyric bottom=${lyricBounds.bottom}, pause top=$pauseTop)",
            lyricBounds.bottom <= pauseTop + 1f,
        )
        val headerBounds = titleNodes[headerIndex].boundsInRoot
        assertTrue(
            "lyrics unfold below the header (header bottom=${headerBounds.bottom}, lyric top=${lyricBounds.top})",
            lyricBounds.top >= headerBounds.bottom - 1f,
        )
        pause.performClick()
        compose.mainClock.advanceTimeBy(300)
        assertEquals("playback control tappable while lyrics expanded", 1, toggled)

        // Collapse back to the cover: controls still there and tappable.
        compose.onNodeWithContentDescription("Lyrics").performClick()
        compose.mainClock.advanceTimeBy(900)
        compose.onAllNodesWithContentDescription("Pause").onLast().assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Pause").onLast().performClick()
        compose.mainClock.advanceTimeBy(300)
        assertEquals(2, toggled)
    }
}
