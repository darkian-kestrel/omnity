package com.darkian.omnity.data.managed

import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.darkian.omnity.data.Http
import com.darkian.omnity.data.download.DownloadAudio
import com.darkian.omnity.data.download.Downloads
import com.darkian.omnity.data.download.RangedFetch
import com.darkian.omnity.data.innertube.StreamResolver
import com.darkian.omnity.data.settings.AppSettings
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the Cache Management screen renders; refreshed after every store mutation. */
data class ManagedUiState(
    val entries: List<ManagedEntry> = emptyList(),
    val logicalBytes: Long = 0L,
    val capacityBytes: Long = 0L,
    val pausedUntilMs: Long = 0L,
    val counters: ManagedCountersSnapshot? = null,
)

/** A managed file handed to Downloads as its byte source (§10). */
data class PromotionSource(
    val file: File,
    val extension: String,
    val sizeBytes: Long,
)

/**
 * The phone-only managed music store (§§3, 5–6): whole-file caching in
 * `noBackupFilesDir/managed_music/`, metadata in the dedicated
 * `noBackupFilesDir/managed_cache.db`. Initialized from `Core.init(phone = true)`
 * only, so TV/Wear/desktop paths run with no store present (D21).
 *
 * There is no YouTube Request Coordinator in this tree to fetch through (see
 * docs/managed-music-storage-phase0.md): managed fetches run on the bounded
 * gate in [AcquisitionEngine] over the app's one HTTP client — the same stack
 * Downloads uses — and the gate can be bound to a coordinator unchanged.
 */
object ManagedMusic {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileOps = RealFileOps()
    private val leases = LeaseRegistry()
    private val clock = SystemManagedClock

    @Volatile private var store: ManagedStore? = null
    @Volatile private var engine: AcquisitionEngine? = null
    @Volatile private var entryStore: SqliteEntryStore? = null
    @Volatile private var paths: ManagedPaths? = null
    @Volatile private var startedFor = 0

    /** Songs whose current playback resolved to a managed file (quality/corruption gates). */
    private val managedPlaying: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The player's start gate, bound by the playback service once it exists. */
    @Volatile private var gate: ManagedGate = object : ManagedGate {
        override fun open() = true
        override fun buffering() = false
    }

    private val _uiState = MutableStateFlow(ManagedUiState())
    val uiState: StateFlow<ManagedUiState> = _uiState.asStateFlow()

    val available: Boolean get() = store != null

    /** The store's counters, for the debug section and tests. Null before init. */
    val counters: ManagedCounters? get() = store?.counters

    @Volatile private var reserveBytes: Long = 512L * 1024 * 1024
    @Volatile private var lastCapacityMb: Int = -1

    fun bindGate(newGate: ManagedGate) {
        gate = newGate
    }

    fun init(app: Application) {
        if (startedFor == System.identityHashCode(app)) return
        startedFor = System.identityHashCode(app)
        val root = File(app.noBackupFilesDir, "managed_music")
        val tmpDir = File(root, "tmp")
        val filesDir = File(root, "files")
        tmpDir.mkdirs()
        filesDir.mkdirs()
        val managedPaths = ManagedPaths(root, tmpDir, filesDir)
        paths = managedPaths

        // D17: purge the legacy song cache exactly once, before anything in this
        // process constructs it (Core.init runs ahead of the service and the UI).
        purgeLegacyOnce(app)

        reserveBytes = computeReserve(filesDir)
        val sqlite = SqliteEntryStore(File(app.noBackupFilesDir, "managed_cache.db"))
        entryStore = sqlite
        val managedStore = ManagedStore(
            entries = sqlite,
            fileOps = fileOps,
            clock = clock,
            leases = leases,
            config = { managedConfig() },
            downloadsCompleteVerified = { songId -> downloadsCompleteVerified(songId) },
            paths = managedPaths,
        )
        managedStore.onChanged = { refreshUi() }
        store = managedStore

        engine = AcquisitionEngine(
            store = managedStore,
            fileOps = fileOps,
            clock = clock,
            fetcher = androidFetcher(),
            // Dynamic read: the playback service binds its player gate later.
            gate = object : ManagedGate {
                override fun open(): Boolean = gate.open()
                override fun buffering(): Boolean = gate.buffering()
            },
            config = { managedConfig() },
            downloadsCompleteVerified = { songId -> downloadsCompleteVerified(songId) },
            resolveFresh = { songId, oldUrl, upgraded -> resolveFresh(songId, oldUrl, upgraded) },
        )

        // Startup reconciliation runs behind playback, never blocking it (§11).
        scope.launch {
            delay(STARTUP_RECONCILE_DELAY_MS)
            runCatching { managedStore.reconcile(startup = true) }
            refreshUi()
        }
        // Lowering the capacity setting evicts at once (§8).
        scope.launch {
            AppSettings.library.collect { lib ->
                val mb = lib.songCacheMb
                if (lastCapacityMb >= 0 && mb < lastCapacityMb) {
                    runCatching { managedStore.sweepEvictions() }
                    refreshUi()
                }
                lastCapacityMb = mb
            }
        }
        ManagedMaintenanceWorker.schedule(app)
        refreshUi()
    }

    private fun computeReserve(filesDir: File): Long {
        val total = fileOps.totalSpace(filesDir)
        val fivePercent = if (total > 0) total / 20 else 0L
        return maxOf(512L * 1024 * 1024, fivePercent)
    }

    private fun managedConfig(): ManagedConfig {
        val lib = AppSettings.library.value
        return ManagedConfig(
            capacityBytes = lib.songCacheMb.toLong() * 1024 * 1024,
            retentionMs = lib.musicCacheRetentionDays.coerceAtLeast(0).toLong() * 24 * 60 * 60 * 1000,
            enabled = lib.autoCacheMusic,
            reserveBytes = reserveBytes,
            allowMetered = lib.cacheOnMobileData || !AppSettings.onMeteredNetwork(),
        )
    }

    /** The one-time legacy purge (D17). Runs before `AudioCache.get` can have locked the directory. */
    private fun purgeLegacyOnce(app: Application) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_LEGACY_PURGED, false)) return
        runCatching { File(app.cacheDir, "audio").deleteRecursively() }
        runCatching { File(app.filesDir, "audio-cache-access.json").delete() }
        prefs.edit().putBoolean(KEY_LEGACY_PURGED, true).apply()
    }

    /** D12 verification: present, exactly the recorded size, and readable. */
    fun downloadsCompleteVerified(songId: String): Boolean {
        val file = Downloads.fileFor(songId) ?: return false
        val entry = Downloads.entryNow(songId) ?: return false
        if (entry.bytes <= 0 || file.length() != entry.bytes) return false
        return runCatching { DownloadAudio.validate(file, null) }.isSuccess
    }

    private suspend fun resolveFresh(
        songId: String,
        oldUrl: String,
        upgraded: Boolean,
    ): AcquisitionRequest? {
        // A 403 is a credential failure: drop the held URL, resolve once (§6).
        StreamResolver.onPlaybackRefused(oldUrl, 403)
        runCatching {
            if (upgraded) StreamResolver.resolveUpgrade(songId) else StreamResolver.resolve(songId)
        }
        val snapshot = StreamResolver.playingSnapshot(songId, upgraded) ?: return null
        val length = snapshot.contentLength ?: return null
        return AcquisitionRequest(
            songId = songId,
            qualifiedAtMs = clock.nowMs(), // the engine restores the original qualifiedAt
            url = snapshot.url,
            headers = snapshot.headers,
            expectedBytes = length,
            mimeType = snapshot.mimeType,
            upgraded = upgraded,
        )
    }

    private fun androidFetcher(): ManagedFetcher = ManagedFetcher { url, headers, part, maxBytes, onProgress ->
        try {
            RangedFetch.fetch(Http.client, url, headers, part, maxBytes = maxBytes, onProgress = onProgress)
            DownloadAudio.validate(part, null)
        } catch (e: FetchFailure) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw FetchFailure(classify(e), e.message ?: e.javaClass.simpleName)
        }
    }

    private fun classify(e: Exception): FetchFailKind {
        val message = e.message.orEmpty()
        return when {
            "403" in message -> FetchFailKind.FORBIDDEN_403
            message.contains("No space", ignoreCase = true) -> FetchFailKind.ENOSPC
            else -> FetchFailKind.NETWORK
        }
    }

    // -- playback-facing API -------------------------------------------------------

    /** Loader-thread lookup (§7): 200 ms read timeout is the caller's; the lease lands inside the lock. */
    suspend fun lookupAndAcquire(songId: String): ManagedEntry? =
        store?.lookupAndAcquire(songId, LeaseOwner.PlayerCurrent)

    /** Lease-free readiness (startup source choice, cast). */
    suspend fun readyEntry(songId: String): ManagedEntry? = store?.lookup(songId)

    /** Compare-and-acquire for the song becoming current (Crossfade tail hand-over). */
    suspend fun acquireCurrent(songId: String): ManagedEntry? =
        store?.lookupAndAcquire(songId, LeaseOwner.PlayerCurrent)

    /** Compare-and-acquire for the song becoming next (Crossfade tail). */
    suspend fun acquireNext(songId: String): ManagedEntry? =
        store?.lookupAndAcquire(songId, LeaseOwner.PlayerNext)

    fun fileForEntry(entry: ManagedEntry): File = paths?.fileFor(entry) ?: File(entry.fileName)

    fun markManagedPlaying(songId: String) {
        managedPlaying += songId
    }

    fun clearManagedPlaying(songId: String) {
        managedPlaying -= songId
    }

    fun isManagedPlaying(songId: String): Boolean = songId in managedPlaying

    /**
     * Re-validation for the decoder-failure branch (§7): size and container magic
     * only. Synchronous and tiny (one stat, one header read) because it runs on
     * the player's error path.
     */
    fun managedFileValid(songId: String): Boolean {
        val currentStore = entryStore ?: return false
        val currentPaths = paths ?: return false
        val entry = currentStore.get(songId) ?: return false
        val file = currentPaths.fileFor(entry)
        if (fileOps.length(file) != entry.sizeBytes) return false
        return ManagedNames.sniff(fileOps.header(file, 16)) != null
    }

    /** Corruption quarantine from the player's error path (§7). */
    fun quarantineCorrupt(songId: String) {
        clearManagedPlaying(songId)
        scope.launch { runCatching { store?.quarantineCorrupt(songId) } }
    }

    fun noteRevalidatedOk(songId: String) {
        clearManagedPlaying(songId)
        store?.counters?.revalidatedOk()
    }

    /**
     * Authoritative lease hand-over on a media-item transition (§7): the old
     * owners are released everywhere, current/next are re-acquired if managed,
     * and songs freed by the release get their deferred deletion attempt.
     */
    fun onPlaybackTransition(currentId: String?, nextId: String?) {
        // Keep only the flags the resolver legitimately set for the incoming
        // songs; anything older is stale (this song may stream from network now).
        managedPlaying.retainAll(listOfNotNull(currentId, nextId).toSet())
        val freed = mutableListOf<String>()
        freed += leases.releaseOwnerEverywhere(LeaseOwner.PlayerCurrent)
        freed += leases.releaseOwnerEverywhere(LeaseOwner.PlayerNext)
        val managedStore = store ?: return
        scope.launch {
            if (currentId != null) managedStore.lookupAndAcquire(currentId, LeaseOwner.PlayerCurrent)
            if (nextId != null) managedStore.lookupAndAcquire(nextId, LeaseOwner.PlayerNext)
            for (id in freed) {
                if (id != currentId && id != nextId) runCatching { managedStore.tryPhysicalDelete(id) }
            }
        }
    }

    /** Service destruction: player leases go, deferred deletes are attempted (D18). */
    fun onPlaybackStopped() {
        val freed = mutableListOf<String>()
        freed += leases.releaseOwnerEverywhere(LeaseOwner.PlayerCurrent)
        freed += leases.releaseOwnerEverywhere(LeaseOwner.PlayerNext)
        managedPlaying.clear()
        val managedStore = store ?: return
        scope.launch {
            for (id in freed) runCatching { managedStore.tryPhysicalDelete(id) }
        }
    }

    // -- acquisition-facing API ------------------------------------------------------

    /** A qualifying listen: touch a cached entry at once, resurrect a pending one, else enqueue. */
    suspend fun touchOnQualify(songId: String, qualifiedAtMs: Long): Boolean =
        store?.touch(songId, qualifiedAtMs) == true

    suspend fun tryResurrect(songId: String, qualifiedAtMs: Long): Boolean =
        store?.resurrect(songId, qualifiedAtMs) == true

    fun enqueueAcquisition(request: AcquisitionRequest): Boolean =
        engine?.enqueue(request) == true

    fun cancelAcquisition(songId: String) {
        engine?.cancelForSong(songId)
    }

    /** Service destruction cancels acquisitions (D18); the engine survives for the next service. */
    fun cancelAllAcquisitions() {
        engine?.close()
    }

    fun recordAbort(reason: String) {
        store?.counters?.aborted(reason)
    }

    // -- promotion-facing API (§10) ----------------------------------------------------

    /** READY → PROMOTING under a lease; the file Downloads should copy instead of fetching. */
    suspend fun beginPromotion(songId: String, downloadId: String): PromotionSource? {
        val managedStore = store ?: return null
        val entry = managedStore.beginPromotion(songId, downloadId) ?: return null
        val currentPaths = paths ?: return null
        return PromotionSource(
            file = currentPaths.fileFor(entry),
            extension = ManagedNames.extensionOf(entry.fileName),
            sizeBytes = entry.sizeBytes,
        )
    }

    /** Downloads complete and verified: the managed copy goes (§10 step 4). */
    suspend fun completePromotion(songId: String) {
        val managedStore = store ?: return
        if (downloadsCompleteVerified(songId)) {
            managedStore.completePromotion(songId)
        } else {
            managedStore.failPromotion(songId)
        }
    }

    suspend fun failPromotion(songId: String, corrupt: Boolean) {
        store?.failPromotion(songId, corrupt)
    }

    // -- cast leases (§7, D23) -----------------------------------------------------------

    fun acquireCastLease(songId: String, sessionId: String) {
        if (entryStore?.get(songId) == null) return
        leases.acquire(songId, LeaseOwner.Cast(sessionId))
    }

    fun releaseCastLease(sessionId: String) {
        val freed = leases.releaseOwnerEverywhere(LeaseOwner.Cast(sessionId))
        val managedStore = store ?: return
        scope.launch {
            for (id in freed) runCatching { managedStore.tryPhysicalDelete(id) }
        }
    }

    fun releaseAllCastLeases() {
        val freed = leases.releaseAllCast()
        val managedStore = store ?: return
        scope.launch {
            for (id in freed) runCatching { managedStore.tryPhysicalDelete(id) }
        }
    }

    // -- UI-facing API -------------------------------------------------------------------

    fun userDelete(songId: String) {
        scope.launch { runCatching { store?.deleteUser(songId) } }
    }

    fun clearAll() {
        scope.launch {
            val managedStore = store ?: return@launch
            val sqlite = entryStore
            runCatching {
                // Capture ids first: after marking, visible stats no longer list them.
                val ids = sqlite?.all()?.filter { it.state == ManagedState.READY }?.map { it.songId }.orEmpty()
                managedStore.clearAll()
                for (id in ids) runCatching { managedStore.tryPhysicalDelete(id) }
            }
        }
    }

    suspend fun reconcilePeriodic() {
        store?.reconcile(startup = false)
        refreshUi()
    }

    fun refreshUi() {
        val managedStore = store ?: return
        scope.launch {
            val stats = runCatching { managedStore.stats() }.getOrNull() ?: return@launch
            _uiState.value = ManagedUiState(
                entries = stats.visibleEntries,
                logicalBytes = stats.logicalBytes,
                capacityBytes = managedConfig().capacityBytes,
                pausedUntilMs = engine?.pausedUntilMs ?: 0L,
                counters = managedStore.counters.snapshot(),
            )
        }
    }

    private const val PREFS = "managed_music"
    private const val KEY_LEGACY_PURGED = "legacy_purged_v1"
    private const val STARTUP_RECONCILE_DELAY_MS = 10_000L
}

/**
 * Periodic reconciliation (§11): one job every 12 h, battery-not-low. This is
 * maintenance only — acquisitions never run here (D18).
 */
class ManagedMaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        ManagedMusic.reconcilePeriodic()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        private const val WORK_NAME = "managed-music-maintenance"

        fun schedule(context: Context) {
            val work = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            val request = PeriodicWorkRequestBuilder<ManagedMaintenanceWorker>(12, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiresBatteryNotLow(true).build(),
                )
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
