// Nothing Phone global theme, ported from Nothing Modes (GPL-3.0) — see
// NothingTheme.kt for the source commit and licence.
//
// v1.11.6 meaningful global-theme preview: it renders the ACTUAL visual
// system of the selected global theme — token colours, typography (display,
// UI and mono labels), shapes, spacing, outlined chips/buttons/toggle, the
// crimson signal dot, and a Dynamic Island pill mock built from the same
// tokens the island's native views use — not a font sample.
package com.darkian.omnity.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DesignTokens
import com.darkian.omnity.data.settings.GlobalTheme
import com.darkian.omnity.data.settings.designTokensFor
import com.darkian.omnity.dynamicisland.ui.Themes

/**
 * A live preview of [globalTheme]: an app card (Nothing components, token
 * type and spacing) above an island pill drawn with the island palette the
 * selected theme resolves to. Updates as soon as the selection changes.
 */
@Composable
fun GlobalThemePreview(dark: Boolean, modifier: Modifier = Modifier) {
    val themeSettings by AppSettings.theme.collectAsState()
    val global = themeSettings.globalTheme
    val tokens = designTokensFor(global, dark)
    val nothing = global == GlobalTheme.NOTHING
    CompositionLocalProvider(LocalDesignTokens provides tokens) {
        MaterialTheme(
            colorScheme = if (nothing) nothingColorScheme(dark) else MaterialTheme.colorScheme,
            typography = if (nothing) NothingTypography else MaterialTheme.typography,
            shapes = if (nothing) NothingShapes else MaterialTheme.shapes,
        ) {
            Column(modifier = modifier.testTag("globalThemePreview"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                var segmented by remember { mutableStateOf(0) }
                var toggled by remember { mutableStateOf(true) }
                NothingCardLarge {
                    NothingEyebrow("Now playing", showRedDot = nothing)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Midnight City",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        "Neon Coast",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(10.dp))
                    NothingInfoRow("Bitrate", "320 KBPS")
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NothingPrimaryButton("Play", onClick = {}, icon = ImageVector.vectorResource(AppIcons.PlayArrow))
                        NothingSecondaryButton("Queue", onClick = {}, icon = ImageVector.vectorResource(AppIcons.QueueMusic))
                        Spacer(Modifier.weight(1f))
                        NothingMicroTag(
                            if (nothing) "Live" else "Material",
                            tone = if (nothing) NothingBadgeTone.RED else NothingBadgeTone.NEUTRAL,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NothingToggle(checked = toggled, onCheckedChange = { toggled = it })
                        Spacer(Modifier.width(10.dp))
                        NothingLabel("Gapless playback")
                    }
                    Spacer(Modifier.height(10.dp))
                    NothingSegmentedControl(listOf("Songs", "Albums"), segmented, { segmented = it })
                }
                IslandPillPreview(tokens, dark)
            }
        }
    }
}

/** The island pill as [tokens] draws it: token surface, token outline stroke,
 *  token-tinted glyph chip and equalizer, mono time label. Under Omnity the
 *  island-only palette applies, exactly as on the real pill. */
@Composable
private fun IslandPillPreview(tokens: DesignTokens, dark: Boolean) {
    val nothing = tokens.theme == GlobalTheme.NOTHING
    val palette = if (nothing) Themes.nothingPalette(dark) else Themes.byId(AppSettings.dynamicIsland.value.theme)
    val bg = Color(palette.bg)
    val fg = Color(palette.fg)
    val accent = Color(tokens.accent)
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, Color(palette.stroke.takeIf { it != 0 } ?: tokens.outline), CircleShape)
            .padding(horizontal = 14.dp)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(if (nothing) NothingShapeTokens.iconChip else CircleShape)
                    .background(Color(palette.surface)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ImageVector.vectorResource(AppIcons.MusicNote),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            // Equalizer bars in the token foreground (crimson last bar = live signal).
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(10.dp, 18.dp, 13.dp, 20.dp).forEachIndexed { index, h ->
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(h)
                            .clip(CircleShape)
                            .background(if (nothing && index == 3) accent else fg),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "01:23",
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = if (nothing) NothingSpaceMono else MaterialTheme.typography.bodyMedium.fontFamily,
            )
        }
    }
}
