package com.darkian.omnity.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.darkian.omnity.data.Http
import com.darkian.omnity.data.innertube.StreamResolver
import com.darkian.omnity.data.lossless.ExternalStreams
import java.io.IOException
import kotlinx.coroutines.runBlocking

/**
 * Where songs are read from: an `omnity://track/<id>` item through the managed
 * music store when the song is kept there, else [resolveTrack] over the network
 * (no disk span cache — ticket D17; [cached] survives only for the add-on
 * rendition path); files, content:// and direct http (a song on your own
 * server) straight from the platform source, and `telegram://` songs through
 * TDLib ([TelegramDataSource]).
 *
 * [PlaybackService]'s player reads through these, and so do short-lived
 * players elsewhere (the music behind Wrapped), so they play songs exactly
 * as the main player does.
 */
@OptIn(UnstableApi::class)
internal class SongSources(context: Context) {
    // The same OkHttp client Innertube and the stream resolver use — a
    // stream URL is bound to the connection context of the request that
    // minted it, so a separate HTTP stack here risks a 403 on playback.
    // No fixed User-Agent: [resolveTrack] sends the minting client's own.
    private val refusing = RefusalReportingDataSource.Factory(OkHttpDataSource.Factory(Http.client))
    // An add-on's file that answers HTTP 429 is waited on and asked again, and one that
    // refuses its link gets a new link from the add-on, rather than the song falling back.
    // A request the player has stopped reading is ended, and the rest asked for when it reads
    // on (see HangUpWhenIdle): below the resolver, so it's the same address, the same file.
    private val http = DataSource.Factory {
        HangUpWhenIdle(RenewingDataSource(refusing.createDataSource(), renew = ExternalStreams::refreshLinkFor, patient = ExternalStreams::isAddonLink))
    }
    // A resolved spec may be a managed-cache file (see resolveTrack): file:// reads go to the
    // platform file source, everything else to the HTTP chain above. Streams never enter the
    // legacy SimpleCache any more (ticket D17) — the managed store, Downloads and the RAM
    // buffer are the retention paths now; the cache below survives for add-on renditions,
    // whose own CacheDataSource in PlaybackService still writes there.
    private val routed = DataSource.Factory {
        ManagedFileRoutingDataSource(
            http.createDataSource(),
            DefaultDataSource.Factory(context, http).createDataSource(),
        )
    }
    private val resolving = ResolvingDataSource.Factory(routed, ::resolveTrack)
    // A FLAC from an external source is fetched in pieces, each as playback nears it (see
    // ChunkedDataSource); YouTube's own streams are read as before.
    private val pieces = DataSource.Factory {
        ChunkedDataSource(resolving.createDataSource()) { spec -> externalStreamKeyOf(spec.uri) != null }
    }

    /** The streaming path playback reads through: managed file when kept, else network. No disk cache. */
    val streams: DataSource.Factory = pieces

    val cached: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(AudioCache.get(context))
        .setUpstreamDataSourceFactory(pieces)
        .setCacheKeyFactory { spec -> cacheKeyOf(spec.uri) ?: spec.key ?: spec.uri.toString() }
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    // Files, content:// and direct http (a song on your own server, a station, an audiobook,
    // a podcast episode from its feed) go straight to the platform source, its http side on the
    // app's one OkHttp client. Named as the app: some podcast hosts (Buzzsprout among them)
    // refuse OkHttp's own "okhttp/…" agent, so their episodes wouldn't play. A request that
    // brings its own User-Agent keeps it.
    // Songs from Telegram stream through TDLib (see TelegramDataSource), in front of the rest.
    val direct: DataSource.Factory = TelegramRoutingDataSource.Factory(
        TelegramDataSource.Factory(),
        DefaultDataSource.Factory(
            context,
            OkHttpDataSource.Factory(Http.client).setDefaultRequestProperties(mapOf("User-Agent" to DIRECT_AGENT)),
        ),
    )

    val routing: DataSource.Factory = SchemeRoutingDataSource.Factory(streams = streams, local = direct)
}

/**
 * Sends a `file://` spec (a managed-cache hit, resolved in [resolveTrack]) to the
 * platform file source and every other scheme to the HTTP chain. The managed
 * resolver runs on ExoPlayer's loader thread, so this stays a plain delegation.
 */
@OptIn(UnstableApi::class)
internal class ManagedFileRoutingDataSource(
    private val http: DataSource,
    private val files: DataSource,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        http.addTransferListener(transferListener)
        files.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val target = if (dataSpec.uri.scheme == "file") files else http
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        active?.close()
        active = null
    }
}

/**
 * Swaps an `omnity://track/<id>` spec for what it stands for, with the headers
 * that source needs.
 *
 * Order (§7): Downloads were already chosen at queue build; here a kept managed
 * file wins next — looked up on this loader thread, leased by compare-and-acquire
 * inside the store lock, no network call and no coordinator permit — and only a
 * miss resolves a stream. External (add-on/JioSaavn) and video items never take
 * the managed path (D20), and a corruption rebuild carries `unmanaged=1`.
 */
@OptIn(UnstableApi::class)
internal fun resolveTrack(dataSpec: DataSpec): DataSpec {
    val videoId = videoIdOf(dataSpec.uri) ?: return dataSpec
    val resolved = try {
        runBlocking {
            val losslessKey = externalStreamKeyOf(dataSpec.uri)
            val managedEligible = losslessKey == null && !isVideoOnlyUri(dataSpec.uri) &&
                !isVideoUri(dataSpec.uri) && !isUnmanagedUri(dataSpec.uri)
            if (managedEligible && com.darkian.omnity.data.managed.ManagedMusic.available) {
                // The 200 ms timeout wraps the read only (§7): lookupAndAcquire reads
                // and leases inside one lock hold, with no await in between.
                val hit = kotlinx.coroutines.withTimeoutOrNull(200L) {
                    com.darkian.omnity.data.managed.ManagedMusic.lookupAndAcquire(videoId)
                }
                if (hit != null) {
                    com.darkian.omnity.data.managed.ManagedMusic.markManagedPlaying(videoId)
                    return@runBlocking android.net.Uri.fromFile(
                        com.darkian.omnity.data.managed.ManagedMusic.fileForEntry(hit),
                    ) to emptyMap<String, String>()
                }
            }
            val url = when {
                losslessKey != null -> ExternalStreams.resolve(videoId, losslessKey)
                isVideoOnlyUri(dataSpec.uri) -> StreamResolver.resolveVideo(videoId, videoHeightOf(dataSpec.uri))
                    ?: throw IllegalStateException("No video stream for $videoId")
                isUpgradedUri(dataSpec.uri) -> StreamResolver.resolveUpgrade(videoId)
                else -> StreamResolver.resolve(videoId)
            }
            // googlevideo expects the media request to look like the client that
            // minted the URL; these are also the headers StreamResolver probed with.
            url.toUri() to if (losslessKey != null) emptyMap() else StreamResolver.mediaHeadersFor(url)
        }
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message ?: com.darkian.omnity.i18n.Tr.f("Couldn't resolve a stream for {0}", videoId), e)
    }
    return dataSpec.withUri(resolved.first).withAdditionalHeaders(resolved.second)
}

/**
 * Tells [StreamResolver] when googlevideo refuses a URL it handed out, so
 * the cached URL is dropped and the next attempt resolves a new one.
 */
@OptIn(UnstableApi::class)
private class RefusalReportingDataSource(
    private val upstream: HttpDataSource,
) : DataSource by upstream {
    // Passed on by hand: Kotlin's `by` skips DataSource's Java default for this one, which
    // answers an empty map, and the FLAC's length in Content-Range went missing (see ChunkedDataSource).
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun open(dataSpec: DataSpec): Long = try {
        upstream.open(dataSpec)
    } catch (e: HttpDataSource.InvalidResponseCodeException) {
        StreamResolver.onPlaybackRefused(dataSpec.uri.toString(), e.responseCode)
        throw e
    }

    class Factory(private val upstream: HttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            RefusalReportingDataSource(upstream.createDataSource())
    }
}

/**
 * Sends streamed tracks through the cache and resolver, and anything else
 * (local `content://` files) straight to the platform data source, so local
 * files neither fill the cache nor go looking for a YouTube stream.
 */
@OptIn(UnstableApi::class)
internal class SchemeRoutingDataSource(
    private val streams: DataSource,
    private val local: DataSource,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        streams.addTransferListener(transferListener)
        local.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val target = if (videoIdOf(dataSpec.uri) != null) streams else local
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        active?.close()
        active = null
    }

    class Factory(
        private val streams: DataSource.Factory,
        private val local: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            SchemeRoutingDataSource(streams.createDataSource(), local.createDataSource())
    }
}

/** The agent direct streams are fetched with: the app's name, as podcast and radio hosts expect. */
internal const val DIRECT_AGENT = "Omnity/1.0 (Android; podcast and radio player)"
