// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md. Ported from upstream's
// modules/screen RecorderService as a native island tool in v1.11.3: the same
// consent → countdown → record → save pipeline, posting island cards straight
// to IslandRepository (upstream posted them through the module SDK host).
package com.darkian.omnity.dynamicisland.recording

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.darkian.omnity.R
import com.darkian.omnity.dynamicisland.core.ActionStyle
import com.darkian.omnity.dynamicisland.core.Colors
import com.darkian.omnity.dynamicisland.core.IslandAction
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.Prefs
import java.util.Calendar

/**
 * Runs one screen recording: Android's consent → 3-2-1 countdown in the island → recording
 * with a red REC timer and Pause / Stop (island card and notification) → saved to
 * Movies/Omnity → a "Saved" card with Play and Share. Started only by the island's
 * Record tool through [CaptureActivity] (explicit user initiation, every time);
 * sound is recorded only when the user picked it in Settings › Dynamic Island.
 *
 * Quality/fps/countdown stay at upstream's defaults (1080p30, 3 s countdown);
 * only the audio choice is a setting, because it gates the microphone.
 */
class RecorderService : Service() {
    enum class State { IDLE, COUNTDOWN, RECORDING, PAUSED, SAVING }

    companion object {
        private const val TAG = "ScreenRecorder"
        const val CARD = "tool:recording"
        const val CARD_SAVED = "tool:recording:saved"
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 7911
        private const val RED = 0xFFFF3B30.toInt()
        private const val GREEN = Colors.GREEN

        @Volatile var instance: RecorderService? = null
            private set
        var state = State.IDLE
            private set
        /** Set when the microphone was refused just now: this one recording has no sound. */
        @Volatile var noSoundOnce = false
        val active get() = state != State.IDLE
        fun elapsedMs() = instance?.capture?.elapsedMs() ?: 0L

        fun start(ctx: Context, code: Int, data: Intent) = ctx.startForegroundService(
            Intent(ctx, RecorderService::class.java).setAction(ACTION_START).putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data))

        fun command(ctx: Context, action: String) { instance?.handle(action) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var capture: ScreenCapture? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var audio = RecordingAudio.NONE
    private var countdown = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        // The person stopped sharing from Android's own controls (status bar chip, lock screen…).
        override fun onStop() { main.post { if (state == State.RECORDING || state == State.PAUSED) handle(ACTION_STOP) else if (state == State.COUNTDOWN) cancel() } }
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); instance = this; createChannel() }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (state == State.IDLE) begin(intent) else Unit
            null -> Unit
            else -> handle(intent.action!!)
        }
        return START_NOT_STICKY
    }

    fun handle(action: String) {
        when (action) {
            ACTION_PAUSE -> if (state == State.RECORDING) { capture?.pause(); state = State.PAUSED; changed() }
            ACTION_RESUME -> if (state == State.PAUSED) { capture?.resume(); state = State.RECORDING; changed() }
            ACTION_STOP -> when (state) {
                State.COUNTDOWN -> cancel()
                State.RECORDING, State.PAUSED -> save()
                else -> Unit
            }
        }
    }

    // ------------------------------------------------------------------ start

    private fun begin(intent: Intent) {
        val configured = runCatching { RecordingAudio.valueOf(Prefs(this).recordingAudio) }.getOrDefault(RecordingAudio.NONE)
        audio = if (noSoundOnce) RecordingAudio.NONE else configured
        noSoundOnce = false
        if (audio.usesMic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) audio = RecordingAudio.NONE
        if (audio.usesPlayback && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) audio = RecordingAudio.NONE
        // Android 14+: the foreground service must be running (type mediaProjection) before asking for the projection.
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or (if (audio.usesMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        state = State.COUNTDOWN
        try { startForeground(NOTIF_ID, notification(), type) } catch (e: Exception) {
            Log.w(TAG, "startForeground refused", e); state = State.IDLE; stopSelf(); return
        }
        val data: Intent? = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
        val p = try { data?.let { getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra(EXTRA_CODE, 0), it) } } catch (e: Exception) { Log.w(TAG, "projection", e); null }
        if (p == null) { error("Android didn't allow recording the screen."); finish(); return }
        p.registerCallback(projectionCallback, main)
        projection = p
        countdown = 3
        tick()
    }

    private fun tick() {
        if (state != State.COUNTDOWN) return
        if (countdown <= 0) { record(); return }
        changed()
        countdown--
        main.postDelayed({ tick() }, 1000)
    }

    private fun record() {
        val p = projection ?: return
        val wm = getSystemService(WindowManager::class.java)
        val bounds = wm.maximumWindowMetrics.bounds
        val (w, h) = ScreenCapture.supportedSize(bounds.width(), bounds.height(), Quality.HD1080, 30)
        val c = Calendar.getInstance()
        val name = Plan.fileName(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND))
        try {
            val u = Recordings.create(this, name) ?: throw IllegalStateException("Couldn't create the video file")
            uri = u
            val fd = contentResolver.openFileDescriptor(u, "rw") ?: throw IllegalStateException("Couldn't open the video file")
            pfd = fd
            val cap = ScreenCapture(p, w, h, resources.displayMetrics.densityDpi, 30, audio, fd.fileDescriptor) { msg ->
                main.post { if (state == State.RECORDING || state == State.PAUSED) { error(msg); save() } }
            }
            capture = cap
            cap.start()
            state = State.RECORDING
            changed()
            if (cap.audioUnavailable) error(if (audio.usesPlayback && !audio.usesMic) "Phone sound isn't available right now, so this recording has no sound." else "Some sound couldn't be recorded on this phone.", alert = false)
        } catch (e: Exception) {
            Log.w(TAG, "record", e)
            error("Couldn't start recording: ${e.message}")
            capture?.stop(); capture = null
            pfd?.close(); pfd = null
            uri?.let { Recordings.delete(this, it) }; uri = null
            finish()
        }
    }

    // ------------------------------------------------------------------ stop

    private fun cancel() { finish() }

    private fun save() {
        val cap = capture ?: return finish()
        state = State.SAVING
        changed()
        Thread {
            val elapsed = cap.elapsedMs()
            val ok = cap.stop()
            runCatching { pfd?.close() }
            val u = uri
            if (u != null) { if (ok) runCatching { Recordings.publish(this, u) } else Recordings.delete(this, u) }
            main.post {
                if (ok && u != null) savedCard(u, elapsed) else error("Nothing was recorded. Try again and record for a little longer.")
                finish()
            }
        }.start()
    }

    private fun finish() {
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        projection = null; capture = null; pfd = null; uri = null
        state = State.IDLE
        IslandRepository.remove(CARD)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ------------------------------------------------------------------ island + notification

    private fun changed() {
        postCard()
        if (state != State.IDLE) getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification())
    }

    private fun postCard() {
        val elapsed = capture?.elapsedMs() ?: 0L
        val now = System.currentTimeMillis()
        val card = when (state) {
            State.COUNTDOWN -> IslandActivity(
                id = CARD, kind = Kind.SYSTEM, packageName = packageName,
                title = "Recording in $countdown…", text = "Screen recording starts in a moment",
                icon = ContextCompat.getDrawable(this, R.drawable.di_ic_record), tintIcon = true, accent = RED,
                compactText = "$countdown", peek = true, peekMs = 1500,
                actions = listOf(IslandAction("Cancel", style = ActionStyle.NEGATIVE, onClick = { handle(ACTION_STOP) })),
                contentHash = ObjectsHash.of(CARD, countdown),
            )
            State.RECORDING -> IslandActivity(
                id = CARD, kind = Kind.TIMER, packageName = packageName,
                title = "Recording Screen", text = if (audio == RecordingAudio.NONE) "No sound" else audio.label,
                icon = ContextCompat.getDrawable(this, R.drawable.di_ic_record), tintIcon = true, accent = RED,
                chronoBase = now - elapsed,
                actions = listOf(
                    IslandAction("Pause", onClick = { handle(ACTION_PAUSE) }),
                    IslandAction("Stop", style = ActionStyle.NEGATIVE, onClick = { handle(ACTION_STOP) }),
                ),
                contentHash = ObjectsHash.of(CARD, "rec", audio, elapsed / 1000),
            )
            State.PAUSED -> IslandActivity(
                id = CARD, kind = Kind.SYSTEM, packageName = packageName,
                title = "Paused · ${Plan.clock(elapsed)}", text = "Nothing is being recorded",
                icon = ContextCompat.getDrawable(this, R.drawable.di_ic_record), tintIcon = true, accent = RED,
                compactText = "Paused",
                actions = listOf(
                    IslandAction("Resume", style = ActionStyle.POSITIVE, onClick = { handle(ACTION_RESUME) }),
                    IslandAction("Stop", style = ActionStyle.NEGATIVE, onClick = { handle(ACTION_STOP) }),
                ),
                contentHash = ObjectsHash.of(CARD, "paused", elapsed / 1000),
            )
            State.SAVING -> IslandActivity(
                id = CARD, kind = Kind.SYSTEM, packageName = packageName,
                title = "Saving…", text = "Finishing the video",
                icon = ContextCompat.getDrawable(this, R.drawable.di_ic_record), tintIcon = true, accent = RED,
                compactText = "…", contentHash = ObjectsHash.of(CARD, "saving"),
            )
            State.IDLE -> { IslandRepository.remove(CARD); return }
        }
        IslandRepository.upsert(card)
    }

    private fun savedCard(u: Uri, elapsed: Long) {
        val now = System.currentTimeMillis()
        val play = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(u, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        IslandRepository.upsert(
            IslandActivity(
                id = CARD_SAVED, kind = Kind.SYSTEM, packageName = packageName,
                title = "Screen Recording Saved", text = "${Plan.clock(elapsed)} · Movies › Omnity",
                icon = ContextCompat.getDrawable(this, R.drawable.symbol_check_rounded), tintIcon = true, accent = GREEN,
                compactText = Plan.clock(elapsed), peek = true, peekMs = 5000, expiresAt = now + 120_000,
                onTap = { runCatching { startActivity(play) } },
                actions = listOf(
                    IslandAction("Play", style = ActionStyle.POSITIVE, onClick = { runCatching { startActivity(play) } }),
                    IslandAction("Share", onClick = { runCatching { startActivity(share) } }),
                ),
                contentHash = ObjectsHash.of(CARD_SAVED, u.toString()),
            )
        )
    }

    private fun error(msg: String, alert: Boolean = true) {
        val now = System.currentTimeMillis()
        IslandRepository.upsert(
            IslandActivity(
                id = CARD_SAVED, kind = Kind.SYSTEM, packageName = packageName,
                title = "Screen Recorder", text = msg,
                icon = ContextCompat.getDrawable(this, R.drawable.symbol_info_rounded), tintIcon = true,
                accent = if (alert) RED else Colors.ORANGE,
                peek = true, peekMs = 4000, expiresAt = now + 15_000,
                contentHash = ObjectsHash.of(CARD_SAVED, msg, now / 1000),
            )
        )
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the screen is being recorded"
            })
    }

    private fun notification(): Notification {
        fun pi(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, RecorderService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, com.darkian.omnity.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val paused = state == State.PAUSED
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.di_ic_record)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return when (state) {
            State.RECORDING, State.PAUSED -> b.setContentTitle(if (paused) "Screen recording paused" else "Recording screen")
                .setContentText(if (audio == RecordingAudio.NONE) "No sound" else audio.label)
                .setUsesChronometer(!paused).setShowWhen(!paused).setWhen(System.currentTimeMillis() - (capture?.elapsedMs() ?: 0))
                .addAction(Notification.Action.Builder(null, if (paused) "Resume" else "Pause", pi(if (paused) ACTION_RESUME else ACTION_PAUSE, 1)).build())
                .addAction(Notification.Action.Builder(null, "Stop", pi(ACTION_STOP, 2)).build()).build()
            State.SAVING -> b.setContentTitle("Saving screen recording").setProgress(0, 0, true).build()
            else -> b.setContentTitle("Starting screen recording").addAction(Notification.Action.Builder(null, "Cancel", pi(ACTION_STOP, 2)).build()).build()
        }
    }
}

/** Small content-hash helper (mirrors the island's Objects.hash usage in trackers). */
private object ObjectsHash {
    fun of(vararg parts: Any?): Int = parts.contentHashCode()
}
