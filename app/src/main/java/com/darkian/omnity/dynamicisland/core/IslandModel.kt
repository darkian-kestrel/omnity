// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.session.MediaController

/**
 * What kind of live activity is shown in the island. The base priority decides which
 * activity wins the main pill when several are running. Trimmed from upstream's set to
 * what Omnity's island shows: calls, timers, navigation, media, promoted/progress
 * ongoing notifications and message previews.
 */
enum class Kind(val basePriority: Int) {
    CALL(100),
    NAVIGATION(80),
    TIMER(70),
    MEDIA(60),
    LIVE(55),
    PROGRESS(50),
    MESSAGE(45),
}

enum class ActionStyle { NORMAL, POSITIVE, NEGATIVE }

/** A button shown in the expanded island. */
class IslandAction(
    val title: String,
    val intent: PendingIntent? = null,
    val style: ActionStyle = ActionStyle.NORMAL,
    /** When set, the action opens an inline text field (quick reply) and receives the text. */
    val onInput: ((String) -> Unit)? = null,
)

data class IslandActivity(
    val id: String,
    val kind: Kind,
    val packageName: String,
    val title: CharSequence,
    val text: CharSequence? = null,
    val icon: Drawable? = null,
    val image: Bitmap? = null,
    val accent: Int = IslandColors.BLUE,
    /** Tint [icon] with [accent] (for monochrome icons). */
    val tintIcon: Boolean = false,
    val compactText: CharSequence? = null,
    /** 0..1, or -1 when there is no progress. */
    val progress: Float = -1f,
    val indeterminate: Boolean = false,
    /** Wall-clock millis. Count-up: start time. Count-down: end time. 0 = none. */
    val chronoBase: Long = 0L,
    val countDown: Boolean = false,
    val incoming: Boolean = false,
    val isPlaying: Boolean = false,
    val media: MediaController? = null,
    val contentIntent: PendingIntent? = null,
    val actions: List<IslandAction> = emptyList(),
    val appLabel: String? = null,
    /** Pop the island open automatically when this activity appears / changes. */
    val peek: Boolean = false,
    /** How long a peek stays open. 0 = until the activity changes (incoming calls). */
    val peekMs: Long = 4000L,
    /** Wall-clock millis at which the activity removes itself. 0 = never. */
    val expiresAt: Long = 0L,
    val priority: Int = kind.basePriority,
    val updatedAt: Long = System.currentTimeMillis(),
    /** Changes whenever the visible content changes; used to de-duplicate peeks. */
    val contentHash: Int = 0,
)

object IslandColors {
    const val GREEN = 0xFF34C759.toInt()
    const val BLUE = 0xFF0A84FF.toInt()
    const val ORANGE = 0xFFFF9F0A.toInt()
    const val RED = 0xFFFF453A.toInt()
    const val PINK = 0xFFFF375F.toInt()

    /** A bright colour picked from artwork, readable on a black island. */
    fun vivid(bitmap: Bitmap?): Int? {
        if (bitmap == null) return null
        return try {
            val src = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
            val px = Bitmap.createScaledBitmap(src, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(px, hsv)
            hsv[1] = hsv[1].coerceAtLeast(0.45f)
            hsv[2] = hsv[2].coerceAtLeast(0.85f)
            Color.HSVToColor(hsv)
        } catch (e: Exception) {
            null
        }
    }
}

fun formatClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0) + 500) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun chronoText(a: IslandActivity): String {
    val now = System.currentTimeMillis()
    return formatClock(if (a.countDown) a.chronoBase - now else now - a.chronoBase)
}
