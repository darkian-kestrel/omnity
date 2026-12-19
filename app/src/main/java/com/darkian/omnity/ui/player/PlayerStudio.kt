package com.darkian.omnity.ui.player

/*
 * Customising the player, opened by holding the cover.
 *
 * Ported from Mochy Music by realidkroo (https://github.com/realidkroo/mochy-music),
 * GPL-3.0. The hold gesture below (holdAnywhere and the rising haptic ramp) is
 * Mochy's StudioHaptics.kt verbatim except for the haptic-strength source, and the
 * sheet follows Mochy's Player Studio taxonomy: layout, background, cover, controls,
 * seek bar, lyrics. Mochy's studio edits its own flagship player through DataStore
 * keys and live tile/camera editors over parts Omnity's player doesn't have; here
 * the same choices write Omnity's existing settings (AppSettings), which the player
 * already reads live, so every option applies as it's touched.
 */

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkian.omnity.data.model.Song
import com.darkian.omnity.data.model.artworkAt
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.ControlStyle
import com.darkian.omnity.data.settings.LyricsAnimation
import com.darkian.omnity.data.settings.PlayerBackground
import com.darkian.omnity.data.settings.PlayerStyle
import com.darkian.omnity.data.settings.SeekbarTime
import com.darkian.omnity.ui.components.Artwork
import com.darkian.omnity.ui.components.FloatingCard
import com.darkian.omnity.ui.components.SheetButton
import com.darkian.omnity.ui.components.SheetTone
import com.darkian.omnity.ui.components.rememberHaptics
import kotlinx.coroutines.launch
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Text
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull

/** How long the hold's rising buzz runs; the studio opens as it peaks (Mochy's ramp length). */
internal const val HoldRampMs = 110L

/**
 * The hold's rising buzz (Mochy's playHoldRamp): a quick vibration rising from barely
 * there to full strength over [HoldRampMs] so the sheet arrives on the peak; a motor
 * without amplitude control gets one short tick. The ceiling follows the player's
 * haptic-strength setting instead of Mochy's config.
 */
internal fun Context.playHoldRamp() {
    val strength = AppSettings.ui.value.hapticStrength
    if (strength <= 0f) return
    val vibrator = vibrator() ?: return
    if (!vibrator.hasVibrator()) return
    val ceiling = (strength * 255f).roundToInt().coerceIn(1, 255)
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()) {
            val steps = 8
            val timings = LongArray(steps) { HoldRampMs / steps }
            // eased, so most of the rise is felt near the end
            val amplitudes = IntArray(steps) { i ->
                val t = (i + 1f) / steps
                (10 + ceiling * t * t).toInt().coerceIn(1, 255)
            }
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(if (ceiling > 180) 28L else 16L)
        }
    }
}

internal fun Context.vibrator(): Vibrator? =
    if (Build.VERSION.SDK_INT >= 31) managerVibrator() else {
        @Suppress("DEPRECATION")
        getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

@RequiresApi(31)
private fun Context.managerVibrator(): Vibrator? =
    (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator

/**
 * A hold on the background under this, held still for the long-press time, calls [onHold]:
 * a touch something under it takes for itself (a button, the seek bar, a cover swipe) is
 * that thing's, so holding those opens nothing. It watches from the outside so nothing
 * under it has to give way, and once it fires the rest of that touch is the hold's.
 * (Mochy's holdAnywhere, verbatim.)
 */
internal fun Modifier.holdAnywhere(enabled: () -> Boolean, onHold: () -> Unit): Modifier =
    pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        val timeout = viewConfiguration.longPressTimeoutMillis
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!enabled()) return@awaitEachGesture
            // the same touch after everything under it has had it: taken means not background
            // Do not reject a stationary hold merely because the cover's swipe/tap
            // recognizer consumed the down event. Movement and release below still
            // distinguish a hold from an actual swipe or a completed double tap.
            val seen = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id }
            if (seen == null || !seen.pressed) return@awaitEachGesture
            // null: the time ran out with the finger still down and still
            val ended = withTimeoutOrNull(timeout) {
                var released = false
                while (!released) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    released = change == null || !change.pressed || event.changes.size > 1 ||
                        (change.position - down.position).getDistance() > slop
                }
                true
            }
            if (ended != null || !enabled()) return@awaitEachGesture
            onHold()
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
        }
    }

/**
 * The customisation sheet: Mochy's studio sections over Omnity's own player settings.
 * Every control writes the same AppSettings field the Settings screen writes, so the
 * player changes live and the choice is kept in one place.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerStudioSheet(onDismiss: () -> Unit, song: Song? = null, lyricLines: List<String> = emptyList()) {
    val ui by AppSettings.ui.collectAsState()
    val theme by AppSettings.theme.collectAsState()
    val apple = ui.playerStyle == PlayerStyle.APPLE_MUSIC
    val coverOwnsItsShape = ui.playerStyle in listOf(
        PlayerStyle.VINYL, PlayerStyle.CASSETTE, PlayerStyle.HALO, PlayerStyle.POLAROID,
    )
    // Like Mochy's studio: the style selector first (swipe sideways between styles,
    // up and down between their variants, tap the centre card or Set to take it),
    // then Edit for the detailed sections below.
    var stage by remember { mutableStateOf(StudioStage.SELECTOR) }

    FloatingCard(
        onDismiss = onDismiss,
        title = "Customise player",
        icon = ImageVector.vectorResource(AppIcons.Tune),
        subtitle = "Hold the cover any time to come back here",
        contentPadding = PaddingValues(0.dp),
        expandable = true,
        startExpanded = true,
        fullFraction = 1f,
        fitContent = false,
        actions = {
            SheetButton("Done", onClick = onDismiss, modifier = Modifier.weight(1f), tone = SheetTone.Primary, closes = true)
        },
    ) {
        if (stage == StudioStage.SELECTOR) {
            StyleSelector(
                song = song,
                lyricLines = lyricLines,
                currentStyle = ui.playerStyle,
                fullScreenCover = ui.fullScreenCover,
                cornerDp = ui.coverCornerDp,
                onSet = { style, variant ->
                    AppSettings.updateUi {
                        it.copy(
                            playerStyle = style,
                            fullScreenCover = variant.fullScreenCover ?: it.fullScreenCover,
                        )
                    }
                    onDismiss()
                },
                onEdit = { stage = StudioStage.EDIT },
                onBack = onDismiss,
            )
        } else {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { stage = StudioStage.SELECTOR }) {
                    Icon(ImageVector.vectorResource(AppIcons.ArrowBack), contentDescription = null, Modifier.size(18.dp))
                    Text("Player styles")
                }
            }

            StudioSection("Background")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerBackground.entries.forEach { background ->
                    FilterChip(
                        selected = theme.playerBackground == background,
                        onClick = { AppSettings.updateTheme { it.copy(playerBackground = background) } },
                        label = { Text(background.label) },
                    )
                }
            }

            StudioSection("Cover")
            StudioSwitch(
                "Full-screen cover art", "Stretches the cover to the player's edges",
                ui.fullScreenCover, enabled = !coverOwnsItsShape,
            ) { v -> AppSettings.updateUi { it.copy(fullScreenCover = v) } }
            if (!coverOwnsItsShape && !ui.fullScreenCover) {
                Text(
                    "Cover corners: ${ui.coverCornerDp} dp",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Slider(
                    value = ui.coverCornerDp.toFloat(),
                    onValueChange = { v -> AppSettings.updateUi { it.copy(coverCornerDp = (v / 4).roundToInt() * 4) } },
                    valueRange = 0f..40f,
                    steps = 9,
                )
            }
            StudioSwitch("Moving cover art", "Slowly drifts and zooms the cover in the player", ui.movingCover) { v ->
                AppSettings.updateUi { it.copy(movingCover = v) }
            }
            StudioSwitch(
                "Glow under the cover", "A soft light under the cover, tinted by the artwork",
                ui.coverGlow, enabled = !ui.fullScreenCover && !coverOwnsItsShape,
            ) { v -> AppSettings.updateUi { it.copy(coverGlow = v) } }
            StudioSwitch("Animated covers", "Loops Apple Music's moving covers in the player", ui.animatedCovers) { v ->
                AppSettings.updateUi { it.copy(animatedCovers = v) }
            }
            StudioSwitch(
                "Double-tap to skip 10 seconds", "Double-tap the cover's sides to jump",
                ui.doubleTapSeek,
            ) { v -> AppSettings.updateUi { it.copy(doubleTapSeek = v) } }

            StudioSection("Controls")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ControlStyle.entries.forEach { style ->
                    FilterChip(
                        selected = ui.controlStyle == style,
                        onClick = { AppSettings.updateUi { it.copy(controlStyle = style) } },
                        enabled = !apple,
                        label = { Text(style.label) },
                    )
                }
            }
            if (apple) {
                Text(
                    "The Apple Music layout draws its own controls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StudioSwitch("Hide volume bar", "Removes the volume slider from the player", ui.hideVolumeBar) { v ->
                AppSettings.updateUi { it.copy(hideVolumeBar = v) }
            }

            StudioSection("Seek bar")
            StudioSwitch("Wavy seek bar", "The bar bends like a waveform", ui.wavySeekbar) { v ->
                AppSettings.updateUi { it.copy(wavySeekbar = v) }
            }
            StudioSwitch(
                "Seek bar waveform", "Bars for the song's loud and quiet parts",
                ui.seekbarWaveform, enabled = !ui.wavySeekbar,
            ) { v -> AppSettings.updateUi { it.copy(seekbarWaveform = v) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SeekbarTime.entries.forEach { time ->
                    FilterChip(
                        selected = ui.seekbarTime == time,
                        onClick = { AppSettings.updateUi { it.copy(seekbarTime = time) } },
                        label = { Text(time.label) },
                    )
                }
            }

            StudioSection("Lyrics")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LyricsAnimation.entries.forEach { animation ->
                    FilterChip(
                        selected = ui.lyricsAnimation == animation,
                        onClick = { AppSettings.updateUi { it.copy(lyricsAnimation = animation) } },
                        label = { Text(animation.label) },
                    )
                }
            }
            StudioSwitch("Glow on the sung line", "A soft light behind the words being sung", ui.lyricsGlow) { v ->
                AppSettings.updateUi { it.copy(lyricsGlow = v) }
            }
        }
        }
    }
}

@Composable
private fun StudioSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun StudioSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

// ---------------------------------------------------------------------------
// The style selector: swipe sideways between styles, up and down between each
// style's variants, tap a side card to bring it centre, tap the centre card (or
// Set) to take it. Each card is a live preview on the song playing now. This is
// the shape of Mochy's PlayerSelector stage, over Omnity's own styles: its
// columns are player styles and its variants are cover shapes.
// ---------------------------------------------------------------------------

private enum class StudioStage { SELECTOR, EDIT }

/** One cover variant of a style, stacked under it in the selector. */
private data class StyleVariant(
    val label: String,
    /** What Set writes to full-screen cover, or null to leave it as it is. */
    val fullScreenCover: Boolean? = null,
    val spinning: Boolean = false,
)

private val styleColumns: List<Pair<PlayerStyle, List<StyleVariant>>> = listOf(
    PlayerStyle.CLASSIC to listOf(
        StyleVariant("Squared", fullScreenCover = false),
        StyleVariant("Full-screen cover", fullScreenCover = true),
    ),
    PlayerStyle.APPLE_MUSIC to listOf(StyleVariant("Edge-to-edge", fullScreenCover = true)),
    PlayerStyle.VINYL to listOf(
        StyleVariant("Record"),
        StyleVariant("Spinning record", spinning = true),
    ),
    PlayerStyle.LYRICS_FIRST to listOf(StyleVariant("Lyrics first")),
    PlayerStyle.MINIMAL to listOf(
        StyleVariant("Squared", fullScreenCover = false),
        StyleVariant("Full-screen cover", fullScreenCover = true),
    ),
    PlayerStyle.CASSETTE to listOf(StyleVariant("Cassette")),
    PlayerStyle.HALO to listOf(StyleVariant("Halo")),
    PlayerStyle.POLAROID to listOf(StyleVariant("Polaroid")),
)

/** The variant a style opens on: the cover shape in use now. */
private fun initialVariant(style: PlayerStyle, variants: List<StyleVariant>, fullScreenCover: Boolean): Int =
    variants.indexOfFirst { it.fullScreenCover == fullScreenCover }.takeIf { it >= 0 } ?: 0

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleSelector(
    song: Song?,
    lyricLines: List<String>,
    currentStyle: PlayerStyle,
    fullScreenCover: Boolean,
    cornerDp: Int,
    onSet: (PlayerStyle, StyleVariant) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val initialPage = styleColumns.indexOfFirst { it.first == currentStyle }.coerceAtLeast(0)
    val hState = rememberPagerState(initialPage = initialPage) { styleColumns.size }
    // Each page's variant as swiped to, for the footer's label and Set button.
    val variantByPage = remember { mutableStateMapOf<Int, Int>() }
    var lastPage by remember { mutableIntStateOf(initialPage) }
    LaunchedEffect(hState.currentPage) {
        if (hState.currentPage != lastPage) {
            lastPage = hState.currentPage
            haptics.tick()
        }
    }
    val page = hState.currentPage.coerceIn(0, styleColumns.lastIndex)
    val (style, variants) = styleColumns[page]
    val variant = variants[(variantByPage[page] ?: initialVariant(style, variants, fullScreenCover)).coerceIn(0, variants.lastIndex)]

    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(ImageVector.vectorResource(AppIcons.ArrowBack), contentDescription = "Back")
            }
            Text(
                style.label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(48.dp))
        }
        Text(
            "Swipe sideways for a style, up and down for its cover. Tap the middle card to take it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )

        HorizontalPager(
            state = hState,
            contentPadding = PaddingValues(horizontal = 52.dp),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxWidth().height(378.dp),
        ) { pageIndex ->
            val (pageStyle, pageVariants) = styleColumns[pageIndex]
            val vState = rememberPagerState(
                initialPage = (variantByPage[pageIndex] ?: initialVariant(pageStyle, pageVariants, fullScreenCover))
                    .coerceIn(0, pageVariants.lastIndex),
            ) { pageVariants.size }
            LaunchedEffect(vState.currentPage) { variantByPage[pageIndex] = vState.currentPage }
            VerticalPager(
                state = vState,
                contentPadding = PaddingValues(vertical = 12.dp),
                pageSpacing = 10.dp,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { variantIndex ->
                val pageVariant = pageVariants[variantIndex]
                val isCentre = pageIndex == hState.currentPage
                StylePreviewCard(
                    style = pageStyle,
                    variant = pageVariant,
                    song = song,
                    lyricLines = lyricLines,
                    cornerDp = cornerDp,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable {
                            if (isCentre) {
                                haptics.press()
                                onSet(pageStyle, pageVariant)
                            } else {
                                scope.launch { hState.animateScrollToPage(pageIndex) }
                            }
                        },
                )
            }
        }

        Text(
            "${variant.label} · ${page + 1} of ${styleColumns.size}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                styleColumns.indices.forEach { index ->
                    val selected = index == page
                    Box(
                        Modifier
                            .width(if (selected) 18.dp else 6.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            ),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onEdit) { Text("Edit") }
                Button(onClick = { haptics.press(); onSet(style, variant) }) { Text("Set") }
            }
        }
    }
}

/** A live preview of one style on the song now playing. */
@Composable
private fun StylePreviewCard(
    style: PlayerStyle,
    variant: StyleVariant,
    song: Song?,
    lyricLines: List<String>,
    cornerDp: Int,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val url = song?.thumbnailUrl?.artworkAt(512)
    Column(
        modifier
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant, shape),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (style) {
                PlayerStyle.VINYL -> VinylPreview(url, variant.spinning)
                PlayerStyle.CASSETTE -> CassettePreview(url)
                PlayerStyle.HALO -> HaloPreview(url)
                PlayerStyle.POLAROID -> PolaroidPreview(url)
                PlayerStyle.LYRICS_FIRST -> LyricsFirstPreview(url, song, lyricLines)
                else -> {
                    // Classic, Minimal and the Apple Music layout: the cover itself,
                    // edge to edge when the variant (or the style) asks for it.
                    val edgeToEdge = variant.fullScreenCover == true || style == PlayerStyle.APPLE_MUSIC
                    Artwork(
                        url,
                        Modifier
                            .fillMaxSize()
                            .then(if (edgeToEdge) Modifier else Modifier.padding(18.dp)),
                        if (edgeToEdge) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(cornerDp.dp),
                    )
                }
            }
        }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Text(
                song?.title ?: style.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                song?.artist ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
                    .background(colors.outlineVariant),
            ) {
                Box(Modifier.fillMaxWidth(0.35f).fillMaxHeight().clip(RoundedCornerShape(50)).background(colors.primary))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0:00", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text(song?.durationText ?: "0:00", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    ImageVector.vectorResource(AppIcons.SkipPrevious),
                    contentDescription = null,
                    Modifier.size(30.dp),
                    tint = colors.onSurfaceVariant,
                )
                Spacer(Modifier.width(18.dp))
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(colors.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ImageVector.vectorResource(AppIcons.PlayArrow),
                        contentDescription = null,
                        Modifier.size(26.dp),
                        tint = colors.onPrimary,
                    )
                }
                Spacer(Modifier.width(18.dp))
                Icon(
                    ImageVector.vectorResource(AppIcons.SkipNext),
                    contentDescription = null,
                    Modifier.size(30.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun VinylPreview(url: String?, spinning: Boolean) {
    val rotation = if (spinning) {
        val transition = rememberInfiniteTransition(label = "selectorDisc")
        transition.animateFloat(
            0f, 360f,
            infiniteRepeatable(tween(durationMillis = 6000, easing = LinearEasing), RepeatMode.Restart),
            label = "selectorDiscSpin",
        ).value
    } else {
        0f
    }
    Box(Modifier.size(212.dp).graphicsLayer { rotationZ = rotation }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            drawCircle(Color(0xFF141414), radius = radius, center = center)
            // grooves on the black ring the label doesn't cover
            for (i in 0..6) {
                val f = 0.68f + i * 0.045f
                drawCircle(
                    Color.White.copy(alpha = 0.09f),
                    radius = radius * f,
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f),
                )
            }
        }
        Artwork(url, Modifier.size(132.dp), CircleShape)
        Box(
            Modifier.size(13.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
    }
}

@Composable
private fun CassettePreview(url: String?) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.padding(22.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1D1D20)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(url, Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(8.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CassetteReel()
            Box(
                Modifier.width(64.dp).height(26.dp).clip(RoundedCornerShape(6.dp))
                    .border(2.dp, colors.onSurfaceVariant, RoundedCornerShape(6.dp)),
            )
            CassetteReel()
        }
        Box(
            Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.25f)),
        )
    }
}

@Composable
private fun CassetteReel() {
    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape)
                .border(3.dp, Color.White.copy(alpha = 0.85f), CircleShape),
        )
        Box(Modifier.size(9.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f)))
    }
}

@Composable
private fun HaloPreview(url: String?) {
    val barColor = MaterialTheme.colorScheme.primary
    Box(Modifier.size(224.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2
            val cy = size.height / 2
            val inner = minOf(cx, cy) * 0.78f
            val bars = 56
            for (i in 0 until bars) {
                val angle = (i.toFloat() / bars) * (Math.PI * 2).toFloat()
                // a fixed lively pattern of bar lengths around the ring
                val w = 0.5f + 0.5f * kotlin.math.sin(i * 2.39f)
                val length = 8.dp.toPx() + 16.dp.toPx() * w
                val dx = kotlin.math.cos(angle)
                val dy = kotlin.math.sin(angle)
                drawLine(
                    barColor.copy(alpha = 0.55f + 0.45f * w),
                    Offset(cx + dx * inner, cy + dy * inner),
                    Offset(cx + dx * (inner + length), cy + dy * (inner + length)),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Artwork(url, Modifier.size(148.dp), CircleShape)
    }
}

@Composable
private fun PolaroidPreview(url: String?) {
    Column(
        Modifier.width(172.dp).rotate(-2f).clip(RoundedCornerShape(4.dp))
            .background(Color.White).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Artwork(url, Modifier.fillMaxWidth().aspectRatio(1f), androidx.compose.ui.graphics.RectangleShape)
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun LyricsFirstPreview(url: String?, song: Song?, lyricLines: List<String>) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(url, Modifier.size(62.dp), RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    song?.title ?: "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song?.artist ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        if (lyricLines.isEmpty()) {
            Text(
                "Lyrics appear here when available",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        } else {
            lyricLines.forEachIndexed { index, line ->
                Text(
                    line,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (index == 0) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = if (index == 0) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        }
    }
}
