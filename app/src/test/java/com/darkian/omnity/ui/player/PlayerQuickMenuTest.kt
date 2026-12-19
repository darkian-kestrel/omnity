package com.darkian.omnity.ui.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class PlayerQuickMenuTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun repeatButtonFiresItsAction() {
        val actions = mutableListOf<QuickAction>()
        var dismissed = false
        compose.setContent {
            OmnityTheme(ThemeSettings()) {
                Box(Modifier.fillMaxSize()) {
                    QuickActionOverlay(
                        visible = { true },
                        onDismiss = { dismissed = true },
                        items = {
                            listOf(
                                QuickItem(QuickAction.MORE, "More", AppIcons.MoreHoriz),
                                QuickItem(QuickAction.REPEAT, "Repeat", AppIcons.Repeat),
                            )
                        },
                        getAnchorRect = { null },
                        reduceAnimation = true,
                        onAction = { actions.add(it) },
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Repeat").assertIsDisplayed()
        val node = compose.onAllNodes(hasContentDescription("Repeat") and hasAnyAncestor(hasTestTag("quickActions")))[0]
        val bounds = node.fetchSemanticsNode().boundsInRoot
        println("QUICKMENU repeat node bounds=$bounds dismissed-before=$dismissed")
        node.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(500)
        println("QUICKMENU after touch actions=$actions dismissed=$dismissed")
        assertEquals(listOf(QuickAction.REPEAT), actions)
        assertTrue("repeat must not dismiss", !dismissed)
    }
}
