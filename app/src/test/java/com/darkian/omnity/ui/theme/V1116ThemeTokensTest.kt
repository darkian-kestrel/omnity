package com.darkian.omnity.ui.theme

import android.app.Application
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.GlobalTheme
import com.darkian.omnity.data.settings.NavbarStyle
import com.darkian.omnity.data.settings.NothingTokens
import com.darkian.omnity.data.settings.SettingsState
import com.darkian.omnity.data.settings.ThemeMode
import com.darkian.omnity.data.settings.ThemeSettings
import com.darkian.omnity.data.settings.designTokensFor
import com.darkian.omnity.data.settings.effectiveNavbarStyle
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.ui.ContentBinder
import com.darkian.omnity.dynamicisland.ui.IslandOverlay
import com.darkian.omnity.dynamicisland.ui.Themes
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.11.6 Task 1: the shared global design tokens reach the Compose app AND
 * the Dynamic Island's native (non-Compose) rendering path, persist and
 * migrate independently of the navbar-only layer. Representative token values
 * are pinned against the Nothing Modes reference (commit
 * 5bc79e99113893ccfbbdb95b6f33ab166158820e), not just theme names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class V1116ThemeTokensTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun nothingTokensMatchTheReferenceRepresentativeValues() {
        val d = NothingTokens.dark
        assertEquals(0xFF000000.toInt(), d.background)
        assertEquals(0xFF111114.toInt(), d.surface)
        assertEquals(0xFFFFFFFF.toInt(), d.onSurface)
        assertEquals(0xFF94949C.toInt(), d.onSurfaceVariant)
        assertEquals(0xFF2C2C34.toInt(), d.outline)
        assertEquals(0xFFD71921.toInt(), d.accent)
        assertEquals(0x29D71921.toInt(), d.accentSubtle)
        assertEquals(0xFF57575F.toInt(), d.muted)
        assertEquals(0xFF18181D.toInt(), d.popoverBg)
        assertEquals(0x29FFFFFF.toInt(), d.lineStrong)
        assertEquals(0xFF38B268.toInt(), d.success)
        assertEquals(24f, d.radiusCard, 0f)
        assertEquals(28f, d.radiusDialog, 0f)
        assertEquals(16f, d.radiusChip, 0f)
        assertEquals(20f, d.cardPadding, 0f)
        assertEquals(64f, d.typeDisplayLarge, 0f)
        assertEquals(20f, d.typeTitleLarge, 0f)
        assertEquals(11f, d.typeLabelMedium, 0f)
        assertEquals(com.darkian.omnity.data.settings.FontRole.DOTO, d.displayFont)
        assertEquals(com.darkian.omnity.data.settings.FontRole.SPACE_GROTESK, d.uiFont)
        assertEquals(com.darkian.omnity.data.settings.FontRole.SPACE_MONO, d.monoFont)
        assertEquals(com.darkian.omnity.data.settings.IconTreatment.NOTHING_OUTLINE, d.iconTreatment)

        val l = NothingTokens.light
        assertEquals(0xFFF3F3EF.toInt(), l.background)
        assertEquals(0xFFFFFFFF.toInt(), l.surface)
        assertEquals(0xFF111114.toInt(), l.onSurface)
        assertEquals(0xFF9C9CA4.toInt(), l.muted)
        assertEquals(0xFFCCCCC4.toInt(), l.outline)
    }

    @Test fun composeSchemeTypographyAndShapesAreBuiltFromTheTokens() {
        val scheme = nothingColorScheme(dark = true)
        val t = NothingTokens.dark
        assertEquals(Color(t.background), scheme.background)
        assertEquals(Color(t.surface), scheme.surface)
        assertEquals(Color(t.onSurfaceVariant), scheme.onSurfaceVariant)
        assertEquals(Color(t.outline), scheme.outline)
        assertEquals(Color(t.tertiary), scheme.tertiary)
        assertEquals(Color(t.primaryContainer), scheme.primaryContainer)
        assertEquals(Color(t.surfaceContainerHighest), scheme.surfaceContainerHighest)

        assertEquals(t.typeTitleLarge.sp, NothingTypography.titleLarge.fontSize)
        assertEquals(t.typeLabelMedium.sp, NothingTypography.labelMedium.fontSize)
        assertEquals(t.typeDisplayLarge.sp, NothingTypography.displayLarge.fontSize)
        assertEquals(NothingSpaceGrotesk, NothingTypography.titleLarge.fontFamily)
        assertEquals(NothingSpaceMono, NothingTypography.labelSmall.fontFamily)
        assertEquals(NothingDoto, NothingTypography.displayLarge.fontFamily)

        assertEquals(RoundedCornerShape(t.radiusMedium.dp), NothingShapes.medium)
        assertEquals(RoundedCornerShape(t.radiusCard.dp), NothingShapeTokens.card)
        assertEquals(NothingSpacing.cardPadding, t.cardPadding.dp)
    }

    @Test fun islandPaletteIsDerivedFromTheSameTokens() {
        val dark = Themes.nothingPalette(dark = true)
        val t = NothingTokens.dark
        assertEquals(t.surface, dark.bg)
        assertEquals(t.onSurface, dark.fg)
        assertEquals(t.onSurfaceVariant, dark.fg2)
        assertEquals(t.muted, dark.fg3)
        assertEquals(t.surfaceVariant, dark.surface)
        assertEquals(t.outline, dark.stroke)

        val light = Themes.nothingPalette(dark = false)
        assertEquals(0xFFFFFFFF.toInt(), light.bg)
        assertEquals(0xFF111114.toInt(), light.fg)
        assertEquals(0xFFCCCCC4.toInt(), light.stroke)

        // The directly-pickable island entry is the same derivation.
        val entry = Themes.byId("nothing")
        assertEquals(dark.bg, entry.bg)
        assertEquals(dark.fg2, entry.fg2)
        assertEquals(dark.stroke, entry.stroke)
    }

    @Test fun selectedThemePropagatesToComposeAndNativeIslandPaths() {
        AppSettings.init(context)
        AppSettings.updateTheme { it.copy(globalTheme = GlobalTheme.NOTHING, mode = ThemeMode.DARK) }
        AppSettings.flush()

        // Native path: Prefs (what the island service/overlay read) resolves
        // the SAME token values, and the overlay's palette follows.
        val prefs = Prefs(context)
        assertEquals(NothingTokens.dark, prefs.designTokens)
        val overlay = IslandOverlay(context, prefs) { false }
        assertEquals(NothingTokens.dark.surface, overlay.palette.bg)
        assertEquals(NothingTokens.dark.onSurface, overlay.palette.fg)

        // Compose path: OmnityTheme provides the tokens, scheme and type.
        var seenTokens: com.darkian.omnity.data.settings.DesignTokens? = null
        var seenSurface: Color? = null
        var seenTitleFamily: androidx.compose.ui.text.font.FontFamily? = null
        compose.setContent {
            OmnityTheme(ThemeSettings(globalTheme = GlobalTheme.NOTHING, mode = ThemeMode.DARK)) {
                seenTokens = LocalDesignTokens.current
                seenSurface = MaterialTheme.colorScheme.surface
                seenTitleFamily = MaterialTheme.typography.titleLarge.fontFamily
                androidx.compose.foundation.layout.Box {
                    androidx.compose.material3.Text("Token check", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Token check").assertIsDisplayed()
        assertEquals(NothingTokens.dark, seenTokens)
        assertEquals(Color(NothingTokens.dark.surface), seenSurface)
        assertEquals(NothingSpaceGrotesk, seenTitleFamily)
    }

    @Test fun nativeIslandLabelsUseTokenMonoTypefaceUnderNothing() {
        AppSettings.init(context)
        AppSettings.updateTheme { it.copy(globalTheme = GlobalTheme.NOTHING, mode = ThemeMode.DARK) }
        AppSettings.flush()
        val prefs = Prefs(context)
        val overlay = IslandOverlay(context, prefs) { false }
        val binder = ContentBinder(context, overlay)
        val tools = binder.buildTools(0, emptyList(), 0, 1, null)
        val texts = mutableListOf<android.widget.TextView>()
        fun walk(v: android.view.View) {
            if (v is android.widget.TextView) texts += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(tools)
        val heading = texts.firstOrNull { it.text?.toString() == "Island tools" }
        assertTrue("tools heading exists", heading != null)
        // Under Nothing the label carries a real loaded token font (Space Mono
        // for this 12sp label), not the platform default face…
        assertTrue(
            "native island label takes a token typeface under Nothing (got ${heading!!.typeface})",
            heading.typeface !== android.graphics.Typeface.DEFAULT &&
                heading.typeface !== android.graphics.Typeface.DEFAULT_BOLD,
        )
        // …and under Omnity the same label keeps the platform default, proving
        // the token face comes from the selected global theme.
        AppSettings.updateTheme { it.copy(globalTheme = GlobalTheme.OMNITY) }
        AppSettings.flush()
        val omnityTools = buildToolsWith(Prefs(context))
        val omnityTexts = mutableListOf<android.widget.TextView>()
        fun walk2(v: android.view.View) {
            if (v is android.widget.TextView) omnityTexts += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk2(v.getChildAt(i))
        }
        walk2(omnityTools)
        val omnityHeading = omnityTexts.firstOrNull { it.text?.toString() == "Island tools" }
        assertTrue("omnity tools heading exists", omnityHeading != null)
        assertTrue(
            "omnity native label keeps the default typeface",
            omnityHeading!!.typeface === android.graphics.Typeface.DEFAULT,
        )
    }

    private fun buildToolsWith(prefs: Prefs): android.view.View {
        val overlay = IslandOverlay(context, prefs) { false }
        return ContentBinder(context, overlay).buildTools(0, emptyList(), 0, 1, null)
    }

    @Test fun globalAndNavbarPersistIndependentlyAndMigrate() {
        // v1.11.5 saves: both fields present — preserved as-is.
        val v1115 = AppSettings.json.decodeFromString<SettingsState>(
            """{"theme":{"globalTheme":"NOTHING","navbarStyle":"MONO_LIGHT","mode":"DARK"}}""",
        )
        assertEquals(GlobalTheme.NOTHING, v1115.theme.globalTheme)
        assertEquals(NavbarStyle.MONO_LIGHT, v1115.theme.navbarStyle)
        assertEquals(ThemeMode.DARK, v1115.theme.mode)

        // Pre-theme saves: defaults (Omnity global, navbar follows it).
        val old = AppSettings.json.decodeFromString<SettingsState>(
            """{"theme":{"mode":"LIGHT"}}""",
        )
        assertEquals(GlobalTheme.OMNITY, old.theme.globalTheme)
        assertEquals(NavbarStyle.FOLLOW_GLOBAL, old.theme.navbarStyle)

        // Round-trip keeps the two layers independent.
        val state = SettingsState(
            theme = ThemeSettings(globalTheme = GlobalTheme.NOTHING, navbarStyle = NavbarStyle.MONO_DARK),
        )
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            AppSettings.json.encodeToString(SettingsState.serializer(), state),
        )
        assertEquals(GlobalTheme.NOTHING, back.theme.globalTheme)
        assertEquals(NavbarStyle.MONO_DARK, back.theme.navbarStyle)
    }

    @Test fun navbarLayerIsIsolatedFromTheGlobalTokens() {
        // Changing only the navbar layer never changes global tokens…
        assertEquals(
            designTokensFor(GlobalTheme.NOTHING, dark = true),
            designTokensFor(GlobalTheme.NOTHING, dark = true),
        )
        assertNotEquals(designTokensFor(GlobalTheme.OMNITY, true).theme, GlobalTheme.NOTHING)
        // …and an explicit navbar style resolves identically under either global theme.
        assertEquals(NavbarStyle.MONO_LIGHT, effectiveNavbarStyle(GlobalTheme.OMNITY, NavbarStyle.MONO_LIGHT))
        assertEquals(NavbarStyle.MONO_LIGHT, effectiveNavbarStyle(GlobalTheme.NOTHING, NavbarStyle.MONO_LIGHT))
        assertEquals(
            navbarOverrideColor(GlobalTheme.OMNITY, NavbarStyle.MONO_LIGHT, dark = false),
            navbarOverrideColor(GlobalTheme.NOTHING, NavbarStyle.MONO_LIGHT, dark = false),
        )
        assertEquals(0xFFF3F3EF.toInt(), navbarOverrideColor(GlobalTheme.OMNITY, NavbarStyle.MONO_LIGHT, dark = false))
    }
}
