package com.darkian.omnity.ui.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.OmnityTheme
import com.darkian.omnity.data.settings.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * v1.11.6 Task 2: the FULL-SCREEN music player's quick-actions popover
 * (`QuickActionOverlay` in PlayerQuickMenu.kt, owned by `PlayerLayout` in
 * PlayerScreen.kt — not any Dynamic Island menu) lays every action out as
 * icon ABOVE label, label directly BELOW the icon and centred, with the
 * whole item as one generous touch target and unchanged callbacks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class PlayerQuickMenuIconAboveLabelTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun setMenu(
        items: List<QuickItem>,
        onAction: (QuickAction) -> Unit,
        onDismiss: () -> Unit,
    ) {
        compose.setContent {
            OmnityTheme(ThemeSettings()) {
                Box(Modifier.fillMaxSize()) {
                    QuickActionOverlay(
                        visible = { true },
                        onDismiss = onDismiss,
                        items = { items },
                        getAnchorRect = { null },
                        reduceAnimation = true,
                        onAction = onAction,
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test fun everyActionIsIconAboveCentredLabel() {
        setMenu(
            listOf(
                QuickItem(QuickAction.MORE, "More", AppIcons.MoreHoriz),
                QuickItem(QuickAction.REPEAT, "Repeat", AppIcons.Repeat, badge = "1"),
                QuickItem(QuickAction.SHARE, "Share", AppIcons.Share),
                QuickItem(QuickAction.DOWNLOAD, "Download", AppIcons.Download),
                QuickItem(QuickAction.PLAYLIST, "Add to playlist", AppIcons.PlaylistAdd),
            ),
            onAction = {},
            onDismiss = {},
        )
        for (action in listOf(QuickAction.MORE, QuickAction.REPEAT, QuickAction.SHARE, QuickAction.DOWNLOAD, QuickAction.PLAYLIST)) {
            val icon = compose.onNodeWithTag("quickActionIcon_${action.name}", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val label = compose.onNodeWithTag("quickActionLabel_${action.name}", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$action label must sit directly below its icon (icon=$icon label=$label)",
                label.top >= icon.bottom - 1f,
            )
            val iconCx = (icon.left + icon.right) / 2f
            val labelCx = (label.left + label.right) / 2f
            assertTrue(
                "$action label must be centred under its icon (iconCx=$iconCx labelCx=$labelCx)",
                abs(iconCx - labelCx) < 24f,
            )
            compose.onNodeWithTag("quickAction_${action.name}").assertWidthIsAtLeast(48.dp)
        }
    }

    @Test fun tappingTheLabelFiresTheActionAndRepeatStaysOpen() {
        val events = mutableListOf<String>()
        setMenu(
            items = listOf(
                QuickItem(QuickAction.REPEAT, "Repeat", AppIcons.Repeat),
                QuickItem(QuickAction.SHARE, "Share", AppIcons.Share),
            ),
            onAction = { events += "action:$it" },
            onDismiss = { events += "dismiss" },
        )
        // Tap on the WORDS (below the icon) works like a tap on the circle.
        compose.onNodeWithText("Repeat").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("action:REPEAT"), events)

        // Non-repeat: dismiss first, then the action (unchanged behaviour).
        compose.onNodeWithText("Share").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("action:REPEAT", "dismiss", "action:SHARE"), events)
    }

    @Test fun longLocalisedLabelStaysCentredBelowItsIcon() {
        setMenu(
            items = listOf(
                QuickItem(QuickAction.PLAYLIST, "Zur Wiedergabeliste hinzufügen", AppIcons.PlaylistAdd),
            ),
            onAction = {},
            onDismiss = {},
        )
        val icon = compose.onNodeWithTag("quickActionIcon_PLAYLIST", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithTag("quickActionLabel_PLAYLIST", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("long label below icon", label.top >= icon.bottom - 1f)
        assertTrue("long label centred", abs((icon.left + icon.right) / 2f - (label.left + label.right) / 2f) < 24f)
        compose.onAllNodesWithText("Zur Wiedergabeliste hinzufügen").fetchSemanticsNodes().isNotEmpty()
            .also { assertTrue(it) }
        compose.onNodeWithTag("quickActionIcon_PLAYLIST", useUnmergedTree = true).assertIsDisplayed()
    }
}
