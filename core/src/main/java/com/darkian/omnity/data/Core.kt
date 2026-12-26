package com.darkian.omnity.data

import android.app.Application
import com.darkian.omnity.data.account.AccountStore
import com.darkian.omnity.data.autoeq.AutoEq
import com.darkian.omnity.data.covers.AlbumCovers
import com.darkian.omnity.data.download.Downloads
import com.darkian.omnity.data.history.History
import com.darkian.omnity.data.innertube.InnerTubeXResolver
import com.darkian.omnity.data.innertube.UpgradedTracks
import com.darkian.omnity.data.lastfm.LastFm
import com.darkian.omnity.data.library.LibraryStore
import com.darkian.omnity.data.listenbrainz.ListenBrainz
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.subsonic.Subsonic
import com.darkian.omnity.playback.QueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Starts the shared services, in the order they depend on each other. */
object Core {
    /** Runs the deferred (non-frame-critical) store inits below, off the main thread. */
    private val deferredScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /**
     * [phone] is false on the watch, which leaves out what only the phone
     * and TV app does: new-release alerts, update checks and usage counts.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun init(app: Application, phone: Boolean = true, form: String = if (phone) "phone" else "tv") {
        // Media3's warnings and errors (a failed load, a decoder that won't
        // start) into the app's own log as well as logcat, for "Copy log".
        androidx.media3.common.util.Log.setLogger(object : androidx.media3.common.util.Log.Logger {
            private val system = androidx.media3.common.util.Log.Logger.DEFAULT
            override fun d(tag: String, message: String, throwable: Throwable?) = system.d(tag, message, throwable)
            override fun i(tag: String, message: String, throwable: Throwable?) = system.i(tag, message, throwable)
            override fun w(tag: String, message: String, throwable: Throwable?) {
                AppLog.add('W', tag, message, throwable)
                system.w(tag, message, throwable)
            }
            override fun e(tag: String, message: String, throwable: Throwable?) {
                AppLog.add('E', tag, message, throwable)
                system.e(tag, message, throwable)
            }
        })
        AppSettings.init(app)
        DataPolicy.init(app)
        com.darkian.omnity.data.lyrics.LyricsTranslator.init(app)
        com.darkian.omnity.data.config.RemoteConfig.init(app)
        com.darkian.omnity.data.addons.AddonStore.init(app)
        com.darkian.omnity.data.addons.AddonOutput.init(app)
        com.darkian.omnity.data.addons.AddonStore.onChanged = com.darkian.omnity.data.lossless.ExternalStreams::retryLookups
        History.init(app)
        com.darkian.omnity.data.reco.HomeEngagement.init(app)
        LoudnessStore.init(app)
        UpgradedTracks.init(app)
        QueueStore.init(app)
        com.darkian.omnity.data.together.Together.init(app)
        com.darkian.omnity.data.connect.Connect.init(app, form)
        LastFm.init(app)
        Subsonic.init(app)
        // Only where the app set a Telegram client (the phone); a no-op elsewhere.
        com.darkian.omnity.data.telegram.Telegram.init(app)
        ListenBrainz.init(app)
        com.darkian.omnity.data.discord.DiscordRpc.init(app)
        com.darkian.omnity.data.reco.SongTraitStore.init(app)
        com.darkian.omnity.data.audiobooks.Audiobooks.init(app)
        com.darkian.omnity.data.radio.Radio.init(app)
        if (phone) {
            // Phone only (D21): TV/Wear run this same core code with no managed store.
            // Runs here, ahead of the player and the UI, so its one-time legacy purge
            // lands before the legacy cache is first constructed in this process.
            com.darkian.omnity.data.managed.ManagedMusic.init(app)
            com.darkian.omnity.data.addons.AddonRefreshWorker.schedule(app)
            com.darkian.omnity.data.articles.ArticleRefreshWorker.schedule(app)
            com.darkian.omnity.data.UpdateCheck.init(app)
            com.darkian.omnity.data.UpdateLock.init(app)
            com.darkian.omnity.data.UpdateCheck.schedule(app)
            com.darkian.omnity.data.Usage.init(app)
        }
        // Spotify sign-in is gone; drop any tokens an earlier version kept.
        app.deleteSharedPreferences("spotify")
        // The waveform seek bar is gone; drop the waveforms an earlier version saved.
        java.io.File(app.filesDir, "waveforms").takeIf { it.exists() }?.let { dir -> Thread { dir.deleteRecursively() }.start() }
        com.darkian.omnity.data.library.ResumePoints.init(app)
        com.darkian.omnity.data.innertube.VideoAvailability.init(app)
        AlbumCovers.init(app)
        com.darkian.omnity.data.local.LocalMetadataEnricher.init(app)
        com.darkian.omnity.data.spotify.SpotifyWebPlayer.init(app)
        com.darkian.omnity.data.spotify.SpotifySync.init(app)
        AutoEq.init(app)
        // Not on a watch: nothing there reads the kept covers, and at every start it went through the
        // whole library's (a hash and a file each) and fetched the missing ones at full size.
        if (form != "watch") com.darkian.omnity.data.library.LibraryArtwork.init(app)
        LibraryStore.init(app)
        Downloads.init(app)
        com.darkian.omnity.data.lyrics.LyricsDisk.init(app)
        com.darkian.omnity.data.lossless.SaavnMatches.init(app)
        com.darkian.omnity.playback.PreloadPlanner.init(app)
        if (phone) com.darkian.omnity.data.download.SmartDownloads.init(app)
        com.darkian.omnity.data.download.DownloadedLists.init(app)
        AccountStore.init(app, KeystoreSealer("omnity.account.session"))
        com.darkian.omnity.data.library.LibraryCache.init(app)
        // After library and account: it sends playlist changes still waiting, when signed in.
        com.darkian.omnity.data.library.PlaylistSync.init(app)
        // On a watch a little after it opens: the whole liked list, page by page, took the CPU from its first screens.
        com.darkian.omnity.data.library.LikedSync.init(startAfterMs = if (form == "watch") 20_000 else 0)
        // After the account and the followed artists: it keeps them in step with YouTube Music's subscriptions.
        if (phone) com.darkian.omnity.data.releases.ArtistSync.init(app)
        InnerTubeXResolver.init(app)

        // Deferred stores: not needed for the first frame or to start playback, and
        // each publishes into its flow/state when ready, so readers before then see
        // the empty default. Their init only reads a file/prefs and starts its save
        // collector (or, for the reco models, restores small prefs), which used to
        // block Application.onCreate on the main thread. Relative order is kept.
        deferredScope.launch {
            com.darkian.omnity.data.history.ListenedCollections.init(app)
            com.darkian.omnity.data.covers.ArtistPhotos.init(app)
            com.darkian.omnity.data.metadata.ArtistGenres.init(app)
            com.darkian.omnity.data.history.MixSnapshots.init(app)
            com.darkian.omnity.data.config.HomeDismissals.init(app)
            com.darkian.omnity.data.reco.TasteModel.init(app)
            com.darkian.omnity.data.reco.ListeningHabits.init(app)
            com.darkian.omnity.data.reco.PlaylistListens.init(app)
            if (phone) com.darkian.omnity.data.releases.NewReleases.init(app)
            com.darkian.omnity.data.podcasts.Podcasts.init(app)
            com.darkian.omnity.data.articles.ArticleStore.init(app)
            com.darkian.omnity.data.articles.ArticleCache.init(app)
        }
    }

    /**
     * Saves at once what's still waiting for its save (each store waits a moment
     * after a change, so a run of changes is written once): the app is leaving
     * the screen or the player is closing, and the process may go any moment.
     */
    fun flush() {
        LibraryStore.flush()
        History.flush()
        com.darkian.omnity.data.articles.ArticleStore.flush()
        com.darkian.omnity.data.articles.ArticleCache.flush()
        com.darkian.omnity.data.local.LocalMetadataEnricher.flush()
        com.darkian.omnity.data.history.ListenedCollections.flush()
        Downloads.flush()
        com.darkian.omnity.data.telegram.Telegram.flush()
        com.darkian.omnity.data.settings.AppSettings.flush()
    }
}
