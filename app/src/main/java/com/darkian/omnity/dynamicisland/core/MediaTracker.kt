// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.media3.session.legacy.MediaControllerCompat
import androidx.media3.session.legacy.MediaSessionCompat
import com.darkian.omnity.lyrics.NowPlayingLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Objects

/**
 * Watches every active MediaSession (Spotify, YouTube Music, JioSaavn, podcasts, video apps)
 * and publishes the one that's playing as the "now playing" activity.
 * Requires notification-listener access (that's what lets us read other apps' sessions).
 */
class MediaTracker(
    private val ctx: Context,
    private val component: ComponentName,
    private val prefs: Prefs,
) {
    companion object { const val ID = "media" }

    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val controllers = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    /**
     * Compat views of the same sessions (v1.11.3), for the repeat/shuffle
     * state the framework MediaController cannot read: MediaSessionCompat /
     * media3 sessions publish it through their extra binder, and pure
     * framework sessions simply report INVALID, which the island shows as
     * "not available" instead of guessing.
     */
    private val compatControllers = HashMap<MediaSession.Token, Pair<MediaControllerCompat, MediaControllerCompat.Callback>>()
    private var lastPlaying: MediaSession.Token? = null
    // v1.11.4: re-publish when the player's own loaded lyrics change (arrive,
    // improve, or clear on a track change), so the expanded island's lyric
    // line follows the same feed as the player screen. This subscribes to
    // NowPlayingLyrics; it never starts a lookup of its own.
    private val lyricsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lyricsJob: Job? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { update(it.orEmpty()) }

    fun start() {
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
            update(msm.getActiveSessions(component))
        } catch (e: SecurityException) {
            // Listener not enabled yet.
        }
        if (lyricsJob == null) {
            lyricsJob = lyricsScope.launch { NowPlayingLyrics.loaded.collect { publish() } }
        }
    }

    fun stop() {
        lyricsJob?.cancel(); lyricsJob = null
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        controllers.values.forEach { (c, cb) -> c.unregisterCallback(cb) }
        controllers.clear()
        compatControllers.values.forEach { (c, cb) -> try { c.unregisterCallback(cb) } catch (_: Exception) {} }
        compatControllers.clear()
        IslandRepository.remove(ID)
    }

    private fun update(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        controllers.keys.filter { it !in tokens }.forEach { t ->
            controllers.remove(t)?.let { (c, cb) -> c.unregisterCallback(cb) }
            compatControllers.remove(t)?.let { (c, cb) -> try { c.unregisterCallback(cb) } catch (_: Exception) {} }
        }
        list.forEach { c ->
            if (!controllers.containsKey(c.sessionToken)) {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) { publish() }
                    override fun onMetadataChanged(metadata: MediaMetadata?) { publish() }
                    override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) { publish() }
                    override fun onSessionDestroyed() {
                        handler.post {
                            controllers.remove(c.sessionToken)?.let { (cc, cbb) -> cc.unregisterCallback(cbb) }
                            compatControllers.remove(c.sessionToken)?.let { (cc, cbb) -> try { cc.unregisterCallback(cbb) } catch (_: Exception) {} }
                            publish()
                        }
                    }
                }
                c.registerCallback(cb, handler)
                controllers[c.sessionToken] = c to cb
                // Compat view for repeat/shuffle state (v1.11.3); optional —
                // sessions without a compat binder just report UNKNOWN.
                try {
                    val compat = MediaControllerCompat(ctx, MediaSessionCompat.Token.fromToken(c.sessionToken))
                    val ccb = object : MediaControllerCompat.Callback() {
                        override fun onRepeatModeChanged(repeatMode: Int) { publish() }
                        override fun onShuffleModeChanged(shuffleMode: Int) { publish() }
                    }
                    compat.registerCallback(ccb, handler)
                    compatControllers[c.sessionToken] = compat to ccb
                } catch (_: Exception) { /* no compat view for this session */ }
            }
        }
        publish()
    }

    private fun publish() {
        val all = controllers.values.map { it.first }
        val playing = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (playing != null) lastPlaying = playing.sessionToken
        val c = playing ?: all.firstOrNull { it.sessionToken == lastPlaying }
        val meta = c?.metadata
        if (c == null || meta == null || !prefs.fMedia) {
            IslandRepository.remove(ID); return
        }
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) { IslandRepository.remove(ID); return }
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val isPlaying = playing != null
        val pkg = c.packageName
        // The session's own queue, when it exposes one (v1.11.2). Framework
        // sessions may publish no queue at all; that stays an honest
        // UNAVAILABLE state in the queue panel, never a fabricated list.
        val queue = queueOf(c)
        val queueState = when {
            queue.isEmpty() -> if (c.queue.isNullOrEmpty()) QueueState.UNAVAILABLE else QueueState.EMPTY
            else -> QueueState.AVAILABLE
        }
        // Repeat/shuffle as the session itself reports them (v1.11.3);
        // UNKNOWN when it exposes no compat state.
        val compat = compatControllers[c.sessionToken]?.first
        val repeatMode = try { compat?.repeatMode ?: PlaybackModeCycle.UNKNOWN } catch (_: Exception) { PlaybackModeCycle.UNKNOWN }
        val shuffleMode = try { compat?.shuffleMode ?: PlaybackModeCycle.UNKNOWN } catch (_: Exception) { PlaybackModeCycle.UNKNOWN }
        // v1.11.4: Omnity's own session carries the player's loaded synced
        // lyrics (NowPlayingLyrics — the player screen's own feed). Other
        // apps' sessions expose no Omnity lyrics, and the metadata media id,
        // when published, must match the loaded song (see IslandLyrics).
        val loadedLyrics = NowPlayingLyrics.loaded.value
        val lyric = IslandLyrics.syncedFor(
            isOwnSession = pkg == ctx.packageName,
            loadedVideoId = loadedLyrics?.videoId,
            loaded = loadedLyrics?.lyrics,
            sessionMediaId = try { meta.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) } catch (_: Exception) { null },
        )
        IslandRepository.upsert(
            IslandActivity(
                id = ID, kind = Kind.MEDIA, packageName = pkg, title = title, text = artist,
                icon = NotificationParser.appIcon(ctx, pkg), image = art,
                accent = Colors.vivid(art) ?: Colors.PINK,
                isPlaying = isPlaying, media = c, contentIntent = c.sessionActivity,
                appLabel = NotificationParser.appLabel(ctx, pkg),
                queue = queue, queueState = queueState,
                repeatMode = repeatMode, shuffleMode = shuffleMode,
                lyricVideoId = lyric?.first, lyricSynced = lyric?.second,
                // Paused media lingers for a minute (like iOS), then disappears.
                expiresAt = if (isPlaying) 0L else System.currentTimeMillis() + 60_000,
                priority = if (isPlaying) Kind.MEDIA.basePriority else 15,
                contentHash = Objects.hash(title, artist, isPlaying, pkg, queue.size, queueState, repeatMode, shuffleMode, IslandLyrics.signature(lyric?.first, lyric?.second)),
            )
        )
    }

    /** Maps the controller's queue to island entries, marking the playing one. */
    private fun queueOf(c: MediaController): List<QueueEntry> {
        val raw = try { c.queue } catch (e: Exception) { null } ?: return emptyList()
        val meta = c.metadata
        val entries = raw.mapNotNull { item ->
            val desc = item.description ?: return@mapNotNull null
            val title = desc.title?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            QueueEntry(
                queueId = item.queueId,
                title = title,
                subtitle = desc.subtitle?.toString(),
            )
        }
        if (entries.isEmpty()) return entries
        return QueueMapping.markCurrent(
            entries,
            meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
        )
    }
}
