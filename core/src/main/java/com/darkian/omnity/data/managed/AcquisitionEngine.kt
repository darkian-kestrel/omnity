package com.darkian.omnity.data.managed

import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One acquisition trigger (§6): the exact source snapshot captured at the
 * qualifying instant (D3, §19B) — URL, the headers that URL needs, expected
 * length and format — plus `qualifiedAt` (D6). Memory-only: a snapshot is
 * never persisted or logged (its URL embeds the client IP).
 */
data class AcquisitionRequest(
    val songId: String,
    val qualifiedAtMs: Long,
    val url: String,
    val headers: Map<String, String>,
    val expectedBytes: Long,
    val mimeType: String,
    val upgraded: Boolean = false,
)

/** In-memory acquisition states (§19C). No database row exists for these. */
enum class AcquisitionState { QUEUED, FETCHING, ABORTED, COMMITTED }

enum class FetchFailKind { NETWORK, FORBIDDEN_403, ENOSPC, REBUFFER, OTHER }

/** Thrown by a fetcher (or the engine's progress wrapper) to abort a fetch. */
class FetchFailure(val kind: FetchFailKind, message: String = kind.name) : Exception(message)

/**
 * Fetches one whole file to [part]. Implementations use the app's upstream HTTP
 * stack with the snapshot headers (Android: `RangedFetch` over `Http.client`,
 * the same route Downloads takes). [onProgress] may throw [FetchFailure] to
 * abort; the engine throws it from its wrapper when the player rebuffers.
 */
fun interface ManagedFetcher {
    suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        part: File,
        maxBytes: Long,
        onProgress: (Float) -> Unit,
    )
}

/**
 * The player's start gate (§6): the player is not buffering and has at least
 * 15 s buffered ahead. `open` is polled by the engine; `buffering` aborts a
 * fetch in flight. Both are cheap volatile reads in production.
 */
interface ManagedGate {
    fun open(): Boolean
    fun buffering(): Boolean
}

/**
 * Owns managed acquisitions in the playback-service lifecycle (D18): track
 * transitions never cancel a fetch; service destruction ([close]) does, leaving
 * no entry. Single-flight per song, global concurrency 1, FIFO queue capped at
 * [QUEUE_CAP] with the oldest dropped. No WorkManager downloading.
 *
 * Commit protocol (§5): admit+reserve → fetch to `tmp/<uuid>.part` → verify
 * length and container magic → re-check Downloads → fsync → atomic rename →
 * fsync dir → one store transaction → release reservation. Any failure after
 * the rename deletes the renamed file (compensation); a crash in that window
 * leaves an orphan only reconciliation can see.
 */
class AcquisitionEngine(
    private val store: ManagedStore,
    private val fileOps: FileOps,
    private val clock: ManagedClock,
    private val fetcher: ManagedFetcher,
    private val gate: ManagedGate,
    private val config: () -> ManagedConfig,
    /** D12 re-check, run again right before commit. */
    private val downloadsCompleteVerified: (songId: String) -> Boolean = { false },
    /** One fresh snapshot after a 403 (§6), or null to give up for the session. */
    private val resolveFresh: suspend (songId: String, oldUrl: String, upgraded: Boolean) -> AcquisitionRequest? = { _, _, _ -> null },
    /** Sleep used for gate polls and the rebuffer requeue delay; tests virtualize it. */
    private val sleeper: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val engineScope = scope
    private val lock = Any()
    private val queue = ArrayDeque<AcquisitionRequest>()
    private val states = HashMap<String, AcquisitionState>()
    private var worker: Job? = null
    private var current: AcquisitionRequest? = null
    private var currentPart: File? = null
    private var reservedBytes = 0L
    private val rebufferRetried = mutableSetOf<String>()

    @Volatile var pausedUntilMs: Long = 0L
        private set

    /** Registers (single-flight) and kicks the worker. False when refused/queued-already. */
    fun enqueue(request: AcquisitionRequest): Boolean {
        val now = clock.nowMs()
        val cfg = config()
        if (!cfg.enabled) {
            store.counters.aborted("disabled")
            return false
        }
        if (!cfg.allowMetered) {
            store.counters.aborted("metered")
            return false
        }
        if (now < pausedUntilMs) {
            store.counters.aborted("paused")
            return false
        }
        synchronized(lock) {
            val existing = states[request.songId]
            if (existing == AcquisitionState.QUEUED || existing == AcquisitionState.FETCHING) return false
            // FIFO cap: the oldest queued request is dropped (§6).
            while (queue.size >= QUEUE_CAP) {
                val dropped = queue.removeFirst()
                states[dropped.songId] = AcquisitionState.ABORTED
                store.counters.aborted("queue-drop")
            }
            queue.addLast(request)
            states[request.songId] = AcquisitionState.QUEUED
        }
        kick()
        return true
    }

    /** Cancels one song's queued/fetching acquisition (§10 step 7). */
    fun cancelForSong(songId: String) {
        val wasCurrent: Boolean
        synchronized(lock) {
            queue.removeAll { it.songId == songId }
            wasCurrent = current?.songId == songId
            if (states[songId] == AcquisitionState.QUEUED) states[songId] = AcquisitionState.ABORTED
        }
        if (wasCurrent) {
            worker?.cancel()
            synchronized(lock) { if (current?.songId == songId) current = null }
            kick()
        }
    }

    fun stateOf(songId: String): AcquisitionState? = synchronized(lock) { states[songId] }

    fun queuedCount(): Int = synchronized(lock) { queue.size }

    /**
     * Service destruction (D18): cancel everything, leave no entry, drop
     * reservations. The scope survives (the playback service may be recreated);
     * only the worker and its in-flight fetch die.
     */
    fun close() {
        synchronized(lock) {
            queue.clear()
            states.replaceAll { _, _ -> AcquisitionState.ABORTED }
            current = null
            worker?.cancel()
            worker = null
        }
        currentPart?.let {
            runCatching { fileOps.delete(it) }
            store.unregisterInFlight(it.name)
        }
        synchronized(lock) {
            currentPart = null
            reservedBytes = 0L
        }
    }

    private fun kick() {
        synchronized(lock) {
            if (worker?.isActive == true) return
            worker = engineScope.launch { runWorker() }
        }
    }

    private suspend fun runWorker() {
        while (engineScope.isActive) {
            val request = synchronized(lock) {
                if (queue.isEmpty()) {
                    worker = null
                    return
                }
                queue.removeFirst().also {
                    current = it
                    states[it.songId] = AcquisitionState.FETCHING
                }
            }
            try {
                process(request)
            } catch (e: CancellationException) {
                // Service destruction or cancelForSong: no entry, part cleaned below.
                synchronized(lock) { states[request.songId] = AcquisitionState.ABORTED }
                currentPart?.let {
                    runCatching { fileOps.delete(it) }
                    store.unregisterInFlight(it.name)
                }
                synchronized(lock) { worker = null }
                kick()
                return
            } finally {
                synchronized(lock) {
                    if (current?.songId == request.songId) current = null
                    currentPart = null
                }
            }
        }
    }

    private suspend fun process(initial: AcquisitionRequest) {
        var request = initial
        var retried403 = false
        while (true) {
            val outcome = attempt(request)
            when (outcome) {
                is AttemptOutcome.Committed -> {
                    synchronized(lock) { states[request.songId] = AcquisitionState.COMMITTED }
                    return
                }
                is AttemptOutcome.Aborted -> {
                    synchronized(lock) { states[request.songId] = AcquisitionState.ABORTED }
                    if (outcome.kind == FetchFailKind.FORBIDDEN_403 && !retried403) {
                        retried403 = true
                        val fresh = resolveFresh(request.songId, request.url, request.upgraded)
                        if (fresh != null) {
                            // qualifiedAt is the original qualifying instant (D6), never the retry's.
                            request = fresh.copy(qualifiedAtMs = request.qualifiedAtMs)
                            continue
                        }
                    }
                    if (outcome.kind == FetchFailKind.REBUFFER && outcome.songId !in rebufferRetried) {
                        rebufferRetried += outcome.songId
                        sleeper(REBUFFER_REQUEUE_MS)
                        synchronized(lock) {
                            states[request.songId] = AcquisitionState.QUEUED
                            queue.addFirst(request)
                        }
                        return
                    }
                    if (outcome.kind == FetchFailKind.ENOSPC) {
                        pausedUntilMs = clock.nowMs() + PAUSE_MS
                        store.counters.paused()
                    }
                    return
                }
            }
        }
    }

    private sealed interface AttemptOutcome {
        data object Committed : AttemptOutcome
        data class Aborted(val kind: FetchFailKind, val songId: String) : AttemptOutcome
    }

    private suspend fun attempt(request: AcquisitionRequest): AttemptOutcome {
        val cfg = config()
        if (!cfg.enabled) {
            store.counters.aborted("disabled")
            return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
        }
        if (!cfg.allowMetered) {
            store.counters.aborted("metered")
            return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
        }
        // Step 1: admit and reserve (dry run included). No fetch when refused.
        val extra = synchronized(lock) { reservedBytes }
        val fail = store.admit(request.songId, request.expectedBytes, extra)
        if (fail != null) {
            store.counters.aborted(fail.name.lowercase())
            if (fail == AdmitFail.LOW_SPACE) {
                pausedUntilMs = clock.nowMs() + PAUSE_MS
                store.counters.paused()
            }
            return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
        }
        synchronized(lock) { reservedBytes += request.expectedBytes }
        var renamedFile: File? = null
        var committed = false
        try {
            // Start gate: wait at most GATE_TIMEOUT_MS, then drop (§6). The deadline
            // runs on the injected clock + sleeper, so tests virtualize the wait.
            val gateDeadline = clock.nowMs() + GATE_TIMEOUT_MS
            while (!gate.open()) {
                if (clock.nowMs() >= gateDeadline) break
                sleeper(GATE_POLL_MS)
            }
            val gateOpen = gate.open()
            if (!gateOpen) {
                store.counters.aborted("gate")
                return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
            }
            store.counters.started()
            val part = File(store.paths.tmpDir, "${UUID.randomUUID()}.part")
            synchronized(lock) { currentPart = part }
            store.registerInFlight(part.name)
            // Step 2: fetch. Rebuffering aborts; the caller requeues once (§6).
            try {
                fetcher.fetch(request.url, request.headers, part, request.expectedBytes) {
                    if (gate.buffering()) {
                        throw FetchFailure(FetchFailKind.REBUFFER, "player rebuffered")
                    }
                }
            } catch (e: FetchFailure) {
                runCatching { fileOps.delete(part) }
                store.unregisterInFlight(part.name)
                store.counters.aborted(
                    when (e.kind) {
                        FetchFailKind.FORBIDDEN_403 -> "403"
                        FetchFailKind.ENOSPC -> "enospc"
                        FetchFailKind.REBUFFER -> "rebuffer"
                        FetchFailKind.NETWORK -> "network"
                        FetchFailKind.OTHER -> "fetch-failed"
                    },
                )
                return AttemptOutcome.Aborted(e.kind, request.songId)
            }
            // Step 3: verify length and container magic (§15 case 4).
            val header = fileOps.header(part, 16)
            val container = ManagedNames.sniff(header)
            if (fileOps.length(part) != request.expectedBytes || container == null) {
                runCatching { fileOps.delete(part) }
                store.unregisterInFlight(part.name)
                store.counters.aborted(if (container == null) "magic" else "truncated")
                return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
            }
            // Step 4: eligibility re-check — Downloads may have won meanwhile.
            if (downloadsCompleteVerified(request.songId)) {
                runCatching { fileOps.delete(part) }
                store.unregisterInFlight(part.name)
                store.counters.aborted("duplicate")
                return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
            }
            // Steps 5–7: fsync, atomic rename, fsync the directory.
            fileOps.fsyncFile(part)
            val finalName = ManagedNames.fileName(request.songId, container.ext)
            val target = store.paths.fileNamed(finalName)
            store.registerInFlight(finalName)
            if (!fileOps.rename(part, target)) {
                runCatching { fileOps.delete(part) }
                store.unregisterInFlight(part.name)
                store.unregisterInFlight(finalName)
                store.counters.aborted("rename")
                return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
            }
            renamedFile = target
            fileOps.fsyncDir(store.paths.filesDir)
            // Step 8: one transaction — insert READY, mark victims. Compensation:
            // a refused commit deletes the renamed file (§15 case 11).
            committed = store.commitReady(
                songId = request.songId,
                fileName = finalName,
                sizeBytes = request.expectedBytes,
                mimeType = container.mimeType,
                container = container.container,
                qualifiedAtMs = request.qualifiedAtMs,
            )
            store.unregisterInFlight(part.name)
            store.unregisterInFlight(finalName)
            if (!committed) {
                runCatching { fileOps.delete(target) }
                store.counters.aborted("commit-refused")
                return AttemptOutcome.Aborted(FetchFailKind.OTHER, request.songId)
            }
            return AttemptOutcome.Committed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Unexpected I/O (including ENOSPC surfaced as IOException by a fetcher
            // that does not classify): part removed, no retry this session (§6).
            currentPart?.let { runCatching { fileOps.delete(it) } }
            if (renamedFile != null && !committed) runCatching { fileOps.delete(renamedFile!!) }
            val enospc = e.message?.contains("No space", ignoreCase = true) == true
            store.counters.aborted(if (enospc) "enospc" else "error")
            return AttemptOutcome.Aborted(
                if (enospc) FetchFailKind.ENOSPC else FetchFailKind.OTHER,
                request.songId,
            )
        } finally {
            synchronized(lock) {
                reservedBytes = (reservedBytes - request.expectedBytes).coerceAtLeast(0L)
            }
        }
    }

    companion object {
        const val QUEUE_CAP = 5
        const val GATE_TIMEOUT_MS = 120_000L
        const val GATE_POLL_MS = 250L
        const val REBUFFER_REQUEUE_MS = 60_000L
        const val PAUSE_MS = 30 * 60_000L
    }
}
