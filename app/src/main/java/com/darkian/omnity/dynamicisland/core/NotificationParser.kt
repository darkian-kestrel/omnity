// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.service.notification.StatusBarNotification
import java.util.Objects

/**
 * Turns a posted notification into an island activity (or null when it shouldn't show).
 * Trimmed from upstream to the foundation Omnity ships: calls, navigation, timers,
 * promoted live updates, progress and message previews. Generic notifications, payments,
 * the inbox and per-app switches upstream carries are not part of this.
 */
object NotificationParser {

    private val iconCache = HashMap<String, Drawable>()
    private val labelCache = HashMap<String, String>()

    fun appIcon(ctx: Context, pkg: String): Drawable? {
        iconCache[pkg]?.let { return it }
        return try {
            ctx.packageManager.getApplicationIcon(pkg).also { iconCache[pkg] = it }
        } catch (e: Exception) {
            null
        }
    }

    fun appLabel(ctx: Context, pkg: String): String = labelCache.getOrPut(pkg) {
        try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    fun parse(ctx: Context, sbn: StatusBarNotification): IslandActivity? {
        val n = sbn.notification ?: return null
        val pkg = sbn.packageName
        // Omnity's own playback notification is the media session's, already tracked
        // richer through MediaTracker; the systemui/android postings aren't activities.
        if (pkg == ctx.packageName || pkg == "android" || pkg == "com.android.systemui") return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val ex: Bundle = n.extras ?: Bundle()
        // Music is handled through MediaSessions (richer + controllable).
        if (ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null

        val ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val title = ex.getCharSequence(Notification.EXTRA_TITLE_BIG)
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)
        val text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequence(Notification.EXTRA_TEXT)
        val label = appLabel(ctx, pkg)
        val icon = appIcon(ctx, pkg) ?: try { n.smallIcon?.loadDrawable(ctx) } catch (e: Exception) { null }
        val large = largeIcon(ctx, n)
        val accent = if (n.color != Notification.COLOR_DEFAULT && n.color != 0) n.color or 0xFF000000.toInt() else IslandColors.BLUE
        val callType = ex.getInt("android.callType", 0) // Notification.CallStyle (1 incoming, 2 ongoing, 3 screening)
        val pMax = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val p = ex.getInt(Notification.EXTRA_PROGRESS, 0)
        val indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val cat = n.category
        val actions = n.actions?.map { toAction(ctx, it) } ?: emptyList()
        val id = "n:" + sbn.key
        val now = System.currentTimeMillis()

        // ---- Calls -------------------------------------------------------------------------
        if (cat == Notification.CATEGORY_CALL || callType != 0) {
            val incoming = callType == 1 || (callType == 0 && actions.any { it.style == ActionStyle.POSITIVE })
            val caller = personName(ex) ?: title ?: label
            return IslandActivity(
                id = id, kind = Kind.CALL, packageName = pkg, title = caller,
                text = if (incoming) "Incoming $label call" else (text ?: label),
                icon = icon, image = large, accent = IslandColors.GREEN,
                compactText = if (incoming) "Call" else null,
                chronoBase = if (!incoming && n.`when` > 0 && n.`when` <= now) n.`when` else 0L,
                incoming = incoming, contentIntent = n.contentIntent, actions = callActions(ex, actions),
                appLabel = label, peek = incoming, peekMs = 0L,
                contentHash = Objects.hash(caller.toString(), incoming),
            )
        }

        // ---- Android 16 Live Updates (promoted ongoing notifications) -----------------------
        val promoted = ex.getBoolean("android.requestPromotedOngoing", false)
        if (ongoing && promoted && (title != null || text != null)) {
            return IslandActivity(
                id = id, kind = Kind.LIVE, packageName = pkg, title = title ?: label, text = text,
                icon = icon, image = large, accent = accent,
                compactText = ex.getCharSequence("android.shortCriticalText") ?: title,
                progress = if (pMax > 0) p.toFloat() / pMax else -1f,
                contentIntent = n.contentIntent, actions = actions.take(2), appLabel = label,
                contentHash = Objects.hash(title?.toString(), text?.toString()),
            )
        }

        // ---- Navigation ----------------------------------------------------------------------
        if (cat == Notification.CATEGORY_NAVIGATION && ongoing) {
            return IslandActivity(
                id = id, kind = Kind.NAVIGATION, packageName = pkg, title = title ?: label, text = text,
                icon = icon, image = large, accent = IslandColors.BLUE, compactText = title,
                contentIntent = n.contentIntent, actions = actions.take(2), appLabel = label,
                contentHash = Objects.hash(title?.toString(), text?.toString()),
            )
        }

        // ---- Timers / stopwatches / anything with a live chronometer ------------------------
        if ((cat == Notification.CATEGORY_STOPWATCH || chrono) && ongoing && n.`when` > 0) {
            return IslandActivity(
                id = id, kind = Kind.TIMER, packageName = pkg, title = title ?: label, text = text,
                icon = icon, image = large, accent = IslandColors.ORANGE, chronoBase = n.`when`, countDown = countDown,
                contentIntent = n.contentIntent, actions = actions.take(3), appLabel = label,
                contentHash = Objects.hash(title?.toString(), n.`when`, countDown),
            )
        }

        // ---- Progress (downloads, uploads, deliveries, cab ETA) -----------------------------
        if ((pMax > 0 || indeterminate) && (ongoing || cat == Notification.CATEGORY_PROGRESS)) {
            val frac = if (pMax > 0) p.toFloat() / pMax else -1f
            return IslandActivity(
                id = id, kind = Kind.PROGRESS, packageName = pkg, title = title ?: label, text = text,
                icon = icon, image = large, accent = accent, progress = frac, indeterminate = indeterminate,
                contentIntent = n.contentIntent, actions = actions.take(3), appLabel = label,
                contentHash = Objects.hash(title?.toString(), (frac * 100).toInt()),
            )
        }

        // ---- Messages -------------------------------------------------------------------------
        if (!ongoing && (cat == Notification.CATEGORY_MESSAGE || ex.containsKey("android.messages")) &&
            (title != null || text != null)
        ) {
            // A MessagingStyle notification carries its messages in "android.messages":
            // bundles with "text" and "sender" (a Person). The latest is the preview.
            val messages = ex.getParcelableArrayList<Bundle>("android.messages")
            val last = messages?.lastOrNull()
            // android.app.Person is API 28+; the island itself is Android 12+, but the
            // parser must stay safe to load on Omnity's older phones too.
            val sender = if (android.os.Build.VERSION.SDK_INT >= 28 && last != null) {
                personNameOf(last, "sender")
            } else {
                null
            }
            val body = last?.getCharSequence("text") ?: text
            val head = when {
                sender != null && body != null && sender.toString() != title?.toString() -> body
                else -> title
            }
            val preview = when {
                sender != null && body != null && sender.toString() != title?.toString() -> "$sender: $body"
                else -> body
            }
            if (head == null && preview == null) return null
            return IslandActivity(
                id = id, kind = Kind.MESSAGE, packageName = pkg, title = head ?: label, text = preview,
                icon = icon, image = large, accent = accent, compactText = head ?: label,
                contentIntent = n.contentIntent, actions = actions.take(3), appLabel = label,
                peek = true, peekMs = 4000L, expiresAt = now + 10_000L,
                contentHash = Objects.hash(head?.toString(), preview?.toString()),
            )
        }

        return null
    }

    private fun largeIcon(ctx: Context, n: Notification): Bitmap? = try {
        n.getLargeIcon()?.loadDrawable(ctx)?.let { drawableToBitmap(it, 128, 128) }
    } catch (e: Exception) {
        null
    }

    private fun drawableToBitmap(d: Drawable, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, w, h)
        d.draw(canvas)
        return bmp
    }

    private fun personName(ex: Bundle): CharSequence? = personNameOf(ex, "android.callPerson")

    /** A `Person`'s name from [bundle] under [key], or null. API 28+ only (see above). */
    @Suppress("DEPRECATION")
    private fun personNameOf(bundle: Bundle, key: String): CharSequence? {
        if (android.os.Build.VERSION.SDK_INT < 28) return null
        return try {
            (bundle.getParcelable(key) as? android.app.Person)?.name
        } catch (e: Exception) {
            null
        }
    }

    private fun styleFor(title: String): ActionStyle {
        val t = title.lowercase()
        return when {
            listOf("answer", "accept", "pick up").any { it in t } -> ActionStyle.POSITIVE
            listOf("decline", "reject", "hang up", "end", "dismiss").any { it in t } -> ActionStyle.NEGATIVE
            else -> ActionStyle.NORMAL
        }
    }

    private fun toAction(ctx: Context, a: Notification.Action): IslandAction {
        val title = a.title?.toString() ?: ""
        val inputs = a.remoteInputs?.filter { it.allowFreeFormInput }
        return if (!inputs.isNullOrEmpty()) {
            val all = a.remoteInputs
            IslandAction(
                title = title, intent = a.actionIntent,
                onInput = { txt -> sendRemoteInput(ctx.applicationContext, a.actionIntent, all, txt) },
            )
        } else {
            IslandAction(title = title, intent = a.actionIntent, style = styleFor(title))
        }
    }

    private fun sendRemoteInput(ctx: Context, pi: PendingIntent?, inputs: Array<RemoteInput>, text: String) {
        pi ?: return
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle()
        inputs.filter { it.allowFreeFormInput }.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        try {
            pi.send(ctx, 0, intent)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun callActions(ex: Bundle, fallback: List<IslandAction>): List<IslandAction> {
        fun pi(key: String) = try { ex.getParcelable(key) as? PendingIntent } catch (e: Exception) { null }
        val decline = pi("android.declineIntent")
        val hangUp = pi("android.hangUpIntent")
        val answer = pi("android.answerIntent")
        val list = mutableListOf<IslandAction>()
        if (decline != null) list += IslandAction("Decline", decline, ActionStyle.NEGATIVE)
        if (hangUp != null) list += IslandAction("End", hangUp, ActionStyle.NEGATIVE)
        if (answer != null) list += IslandAction("Answer", answer, ActionStyle.POSITIVE)
        return if (list.isNotEmpty()) list else fallback.take(3)
    }
}
