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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.ControlStyle
import com.darkian.omnity.data.settings.LyricsAnimation
import com.darkian.omnity.data.settings.PlayerBackground
import com.darkian.omnity.data.settings.PlayerStyle
import com.darkian.omnity.data.settings.SeekbarTime
import com.darkian.omnity.ui.components.FloatingCard
import com.darkian.omnity.ui.components.SheetButton
import com.darkian.omnity.ui.components.SheetTone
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
            val seen = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id }
            if (seen == null || seen.isConsumed) return@awaitEachGesture
            // null: the time ran out with the finger still down and still
            val ended = withTimeoutOrNull(timeout) {
                var released = false
                while (!released) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    released = change == null || !change.pressed || event.changes.size > 1 ||
                        (change.position - down.position).getDistance() > slop || change.isConsumed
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
internal fun PlayerStudioSheet(onDismiss: () -> Unit) {
    val ui by AppSettings.ui.collectAsState()
    val theme by AppSettings.theme.collectAsState()
    val apple = ui.playerStyle == PlayerStyle.APPLE_MUSIC
    val coverOwnsItsShape = ui.playerStyle in listOf(
        PlayerStyle.VINYL, PlayerStyle.CASSETTE, PlayerStyle.HALO, PlayerStyle.POLAROID,
    )

    FloatingCard(
        onDismiss = onDismiss,
        title = "Customise player",
        icon = ImageVector.vectorResource(AppIcons.Tune),
        subtitle = "Hold the cover any time to come back here",
        contentPadding = PaddingValues(0.dp),
        expandable = true,
        fullFraction = 1f,
        fitContent = false,
        actions = {
            SheetButton("Done", onClick = onDismiss, modifier = Modifier.weight(1f), tone = SheetTone.Primary, closes = true)
        },
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioSection("Player layout")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The Apple Music layout stretches the cover edge to edge, as in Settings.
                PlayerStyle.entries.forEach { style ->
                    FilterChip(
                        selected = ui.playerStyle == style,
                        onClick = {
                            AppSettings.updateUi {
                                it.copy(
                                    playerStyle = style,
                                    fullScreenCover = it.fullScreenCover || style == PlayerStyle.APPLE_MUSIC,
                                )
                            }
                        },
                        label = { Text(style.label) },
                    )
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
