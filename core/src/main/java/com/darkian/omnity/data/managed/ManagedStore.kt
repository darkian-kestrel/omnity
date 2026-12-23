package com.darkian.omnity.data.managed

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where managed files live. All relative names resolve inside [filesDir] (§5). */
data class ManagedPaths(
    val rootDir: File,
    val tmpDir: File,
    val filesDir: File,
) {
    fun fileFor(entry: ManagedEntry): File = fileNamed(entry.fileName)
    fun fileNamed(fileName: String): File = File(filesDir, fileName)
}

/**
 * The managed-cache state machine (§§4–5, 8–9, 11). Every transition is one
 * transaction under [mutex] (I6). Files are whole songs, owned outright (D1);
 * a READY row implies a valid complete file (I1), enforced here at commit and
 * lazily at lookup, eagerly at reconcile.
 *
 * All expiry/eviction/deletion decisions are pure functions of the rows, the
 * injected [clock], lease state and [ManagedConfig] — no Android types, so the
 * policy core is JVM-testable with a fake store, fake files and a fake clock.
 */
class ManagedStore(
    private val entries: EntryStore,
    private val fileOps: FileOps,
    private val clock: ManagedClock,
    private val leases: LeaseRegistry,
    private val config: () -> ManagedConfig,
    /** D12: the song's download is complete (size and readability verified). */
    private val downloadsCompleteVerified: (songId: String) -> Boolean = { false },
    val paths: ManagedPaths,
) {
    private val mutex = Mutex()

    val counters = ManagedCounters()

    /** Invoked after every mutation so the owner can refresh derived UI state. */
    @Volatile var onChanged: (() -> Unit)? = null

    /** File names an in-flight commit/fetch owns; reconciliation must never delete them (I7). */
    private val inFlightFiles = mutableSetOf<String>()

    @Volatile private var lastSweepAt: Long = 0L

    // -- in-flight registration (called by acquisition around rename/commit) -----

    fun registerInFlight(fileName: String) {
        synchronized(inFlightFiles) { inFlightFiles += fileName }
    }

    fun unregisterInFlight(fileName: String) {
        synchronized(inFlightFiles) { inFlightFiles -= fileName }
    }

    fun isInFlight(fileName: String): Boolean = synchronized(inFlightFiles) { fileName in inFlightFiles }

    // -- reads -------------------------------------------------------------------

    fun peek(songId: String): ManagedEntry? = entries.get(songId)

    /** Synchronous, lock-free-ish peek for hot paths (validation, cast). Rows only — no file stat. */
    fun peekReady(songId: String): ManagedEntry? {
        val entry = entries.get(songId) ?: return null
        if (entry.state != ManagedState.READY) return null
        if (entry.isExpired(clock.nowMs(), config().retentionMs)) return null
        return entry
    }

    /**
     * Playback lookup (§7): READY, unexpired, file length matches — then the
     * lease is compare-and-acquired inside the same lock hold, with no await
     * between read and acquire, so a lookup timeout can never strand a lease.
     */
    suspend fun lookupAndAcquire(songId: String, owner: LeaseOwner): ManagedEntry? = mutex.withLock {
        val entry = entries.get(songId)
        if (entry == null) {
            counters.miss()
            return@withLock null
        }
        if (entry.state != ManagedState.READY) {
            counters.miss()
            return@withLock null
        }
        val now = clock.nowMs()
        if (entry.isExpired(now, config().retentionMs)) {
            counters.expiredLookup()
            return@withLock null
        }
        if (fileOps.length(paths.fileFor(entry)) != entry.sizeBytes) {
            counters.staleLookup()
            return@withLock null
        }
        leases.acquire(songId, owner)
        counters.hit()
        entry
    }

    /** Lookup without leasing (startup source choice, cast membership checks). */
    suspend fun lookup(songId: String): ManagedEntry? = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock null
        if (entry.state != ManagedState.READY) return@withLock null
        if (entry.isExpired(clock.nowMs(), config().retentionMs)) return@withLock null
        if (fileOps.length(paths.fileFor(entry)) != entry.sizeBytes) return@withLock null
        entry
    }

    /** Statistics derived from queries (§4): logical usage counts READY+PROMOTING. */
    suspend fun stats(): ManagedStats = mutex.withLock { statsLocked(config()) }

    private fun statsLocked(cfg: ManagedConfig): ManagedStats {
        val rows = entries.all()
        val logical = rows.filter { it.state == ManagedState.READY || it.state == ManagedState.PROMOTING }
            .sumOf { it.sizeBytes }
        val physical = rows.sumOf { it.sizeBytes }
        val visible = rows.filter { it.state == ManagedState.READY || it.state == ManagedState.PROMOTING }
            .sortedBy { it.expiresAt(cfg.retentionMs) }
        return ManagedStats(logical, physical, visible)
    }

    // -- qualifying-touch and resurrection (D6, D13) ------------------------------

    /** A qualifying listen on an already-cached song: `lastPlayedAt` moves at once. */
    suspend fun touch(songId: String, qualifiedAtMs: Long): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        if (entry.state != ManagedState.READY) return@withLock false
        entries.put(entry.copy(lastPlayedAt = qualifiedAtMs))
        changed()
        true
    }

    /**
     * D13 resurrection: `PENDING_DELETE(EXPIRED|EVICTED)` becomes READY atomically
     * when the file is intact, unquarantined and not superseded by a download.
     * Never USER, CLEARED, CORRUPT, PROMOTED or DUPLICATE.
     */
    suspend fun resurrect(songId: String, qualifiedAtMs: Long): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        if (entry.state != ManagedState.PENDING_DELETE) return@withLock false
        if (entry.deleteReason != DeleteReason.EXPIRED && entry.deleteReason != DeleteReason.EVICTED) {
            return@withLock false
        }
        if (fileOps.length(paths.fileFor(entry)) != entry.sizeBytes) return@withLock false
        if (downloadsCompleteVerified(songId)) return@withLock false
        entries.put(
            entry.copy(
                state = ManagedState.READY,
                lastPlayedAt = qualifiedAtMs,
                deleteReason = null,
                pendingSince = null,
                deleteAttempts = 0,
                nextDeleteRetryAt = 0L,
            ),
        )
        changed()
        true
    }

    // -- admission (§5 step 1, §8) -------------------------------------------------

    /**
     * Whether a fetch of [expectedBytes] may start. Dry run: nothing is marked.
     * [extraReservedBytes] is what other in-flight acquisitions already reserved.
     */
    suspend fun admit(songId: String, expectedBytes: Long, extraReservedBytes: Long = 0L): AdmitFail? =
        mutex.withLock {
            val cfg = config()
            if (!cfg.enabled) return@withLock AdmitFail.DISABLED
            if (expectedBytes <= 0L) return@withLock AdmitFail.UNKNOWN_SIZE
            if (expectedBytes > cfg.maxEntryBytes()) return@withLock AdmitFail.TOO_BIG
            val usable = fileOps.usableSpace(paths.filesDir)
            // usableSpace is statvfs-backed on Android: 0 means full, not unknown.
            if (usable < cfg.reserveBytes + expectedBytes + extraReservedBytes) {
                return@withLock AdmitFail.LOW_SPACE
            }
            val rows = entries.all()
            val logical = rows.filter { it.state == ManagedState.READY || it.state == ManagedState.PROMOTING }
                .sumOf { it.sizeBytes }
            val evictionCandidates = evictionCandidatesLocked(rows, excludeSongId = songId)
            val evictable = evictionCandidates.sumOf { it.sizeBytes }
            if (logical - evictable + expectedBytes > cfg.capacityBytes) return@withLock AdmitFail.NO_ROOM
            val physical = rows.sumOf { it.sizeBytes } + extraReservedBytes
            if (physical + expectedBytes > cfg.capacityBytes + PHYSICAL_SLACK_BYTES) {
                return@withLock AdmitFail.PHYSICAL_FULL
            }
            null
        }

    // -- commit (§5 steps 4–8; the file is already renamed into files/ by the caller)

    /**
     * Inserts the READY row and marks eviction victims, in one transaction.
     * Returns false when the commit must be compensated by deleting the renamed
     * file (the song entered Downloads meanwhile, or the row was taken).
     */
    suspend fun commitReady(
        songId: String,
        fileName: String,
        sizeBytes: Long,
        mimeType: String,
        container: String,
        qualifiedAtMs: Long,
    ): Boolean = mutex.withLock {
        if (downloadsCompleteVerified(songId)) return@withLock false
        val now = clock.nowMs()
        entries.put(
            ManagedEntry(
                songId = songId,
                fileName = fileName,
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                container = container,
                createdAt = now,
                lastPlayedAt = qualifiedAtMs,
                state = ManagedState.READY,
            ),
        )
        markEvictionsLocked(config(), excludeSongId = songId)
        counters.committed(sizeBytes)
        changed()
        true
    }

    // -- deletion (§9): logical first, physical when unleased ----------------------

    /**
     * Sets PENDING_DELETE (one transaction; READY/PROMOTING observers update at
     * once) and attempts the physical delete. PROMOTING rows refuse USER,
     * CLEARED, EXPIRED and EVICTED (I4) but accept CORRUPT and PROMOTED.
     */
    suspend fun markPending(songId: String, reason: DeleteReason): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        if (!markPendingLocked(entry, reason)) return@withLock false
        changed()
        if (tryPhysicalDeleteLocked(songId)) true else false
    }

    private fun markPendingLocked(entry: ManagedEntry, reason: DeleteReason): Boolean {
        if (entry.state == ManagedState.PENDING_DELETE) return false
        if (entry.state == ManagedState.PROMOTING &&
            reason in setOf(DeleteReason.USER, DeleteReason.CLEARED, DeleteReason.EXPIRED, DeleteReason.EVICTED)
        ) {
            return false // I4
        }
        entries.put(
            entry.copy(
                state = ManagedState.PENDING_DELETE,
                deleteReason = reason,
                pendingSince = clock.nowMs(),
            ),
        )
        return true
    }

    /** User delete (§9): logical delete is immediate; physical waits for the last lease. */
    suspend fun deleteUser(songId: String): Boolean = markPending(songId, DeleteReason.USER)

    /** Clear-all (§12): skips PROMOTING (I4). */
    suspend fun clearAll(): Int = mutex.withLock {
        val now = clock.nowMs()
        var count = 0
        for (entry in entries.all()) {
            if (entry.state != ManagedState.READY) continue
            entries.put(
                entry.copy(
                    state = ManagedState.PENDING_DELETE,
                    deleteReason = DeleteReason.CLEARED,
                    pendingSince = now,
                ),
            )
            count++
        }
        if (count > 0) changed()
        count
    }

    /**
     * Physical deletion for [songId]: only with zero lease owners (I3). Failed
     * deletes keep the row and retry with backoff 1 min, 5 min, 30 min, then at
     * every sweep (§8). Returns true when the entry is fully gone.
     */
    suspend fun tryPhysicalDelete(songId: String): Boolean = mutex.withLock {
        tryPhysicalDeleteLocked(songId)
    }

    private fun tryPhysicalDeleteLocked(songId: String): Boolean {
        val entry = entries.get(songId) ?: return true
        if (entry.state != ManagedState.PENDING_DELETE) return false
        if (leases.hasOwner(songId)) {
            noteDeferred()
            return false
        }
        val file = paths.fileFor(entry)
        return if (fileOps.delete(file)) {
            entries.remove(songId)
            changed()
            true
        } else {
            val now = clock.nowMs()
            val attempts = entry.deleteAttempts + 1
            val backoff = when (attempts) {
                1 -> 60_000L
                2 -> 5 * 60_000L
                else -> 30 * 60_000L
            }
            entries.put(entry.copy(deleteAttempts = attempts, nextDeleteRetryAt = now + backoff))
            noteDeferred()
            false
        }
    }

    private fun noteDeferred() {
        val now = clock.nowMs()
        val pending = entries.all().filter { it.state == ManagedState.PENDING_DELETE }
        val oldest = pending.mapNotNull { it.pendingSince }.minOrNull()
        counters.deferred(pending.size, if (oldest == null) 0L else maxOf(0L, now - oldest))
    }

    // -- expiry and eviction (§8) ---------------------------------------------------

    /**
     * Marks expired READY rows PENDING_DELETE(EXPIRED), then attempts their
     * physical deletes. Lazy lookup enforcement is the correctness path; this
     * sweep is housekeeping. Clock guard: a backwards clock skips the sweep.
     */
    suspend fun sweepExpired(): Int = mutex.withLock {
        val now = clock.nowMs()
        if (now < lastSweepAt) return@withLock 0
        lastSweepAt = now
        val cfg = config()
        var marked = 0
        for (entry in entries.all()) {
            if (entry.state == ManagedState.READY && entry.isExpired(now, cfg.retentionMs)) {
                entries.put(
                    entry.copy(
                        state = ManagedState.PENDING_DELETE,
                        deleteReason = DeleteReason.EXPIRED,
                        pendingSince = now,
                    ),
                )
                counters.expired()
                marked++
            }
        }
        if (marked > 0) changed()
        for (id in entries.all().filter { it.state == ManagedState.PENDING_DELETE }.map { it.songId }) {
            tryPhysicalDeleteLocked(id)
        }
        marked
    }

    /** Evicts least-recently-listened unleased READY rows until logical usage fits capacity. */
    suspend fun sweepEvictions(): Int = mutex.withLock {
        val marked = markEvictionsLocked(config(), excludeSongId = null)
        if (marked > 0) {
            changed()
            for (id in entries.all().filter { it.state == ManagedState.PENDING_DELETE }.map { it.songId }) {
                tryPhysicalDeleteLocked(id)
            }
        }
        marked
    }

    /** LRU candidates: READY, unleased, never PROMOTING, oldest `lastPlayedAt` first. */
    private fun evictionCandidatesLocked(rows: List<ManagedEntry>, excludeSongId: String?): List<ManagedEntry> =
        rows.filter {
            it.state == ManagedState.READY && it.songId != excludeSongId && !leases.hasOwner(it.songId)
        }.sortedWith(compareBy<ManagedEntry> { it.lastPlayedAt }.thenBy { it.songId })

    private fun markEvictionsLocked(cfg: ManagedConfig, excludeSongId: String?): Int {
        val now = clock.nowMs()
        var logical = entries.all()
            .filter { it.state == ManagedState.READY || it.state == ManagedState.PROMOTING }
            .sumOf { it.sizeBytes }
        var marked = 0
        for (victim in evictionCandidatesLocked(entries.all(), excludeSongId)) {
            if (logical <= cfg.capacityBytes) break
            entries.put(
                victim.copy(
                    state = ManagedState.PENDING_DELETE,
                    deleteReason = DeleteReason.EVICTED,
                    pendingSince = now,
                ),
            )
            counters.evicted()
            logical -= victim.sizeBytes
            marked++
        }
        return marked
    }

    // -- promotion (§10) -------------------------------------------------------------

    /** READY → PROMOTING under a Promotion lease. Null when there is nothing to promote. */
    suspend fun beginPromotion(songId: String, downloadId: String): ManagedEntry? = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock null
        if (entry.state != ManagedState.READY) return@withLock null
        if (fileOps.length(paths.fileFor(entry)) != entry.sizeBytes) return@withLock null
        val promoting = entry.copy(state = ManagedState.PROMOTING)
        entries.put(promoting)
        leases.acquire(songId, LeaseOwner.Promotion(downloadId))
        changed()
        promoting
    }

    /** Downloads verified the asset complete: PENDING_DELETE(PROMOTED), lease released (I5). */
    suspend fun completePromotion(songId: String): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        if (entry.state != ManagedState.PROMOTING) return@withLock false
        entries.put(
            entry.copy(
                state = ManagedState.PENDING_DELETE,
                deleteReason = DeleteReason.PROMOTED,
                pendingSince = clock.nowMs(),
            ),
        )
        leases.releaseKind(songId) { it is LeaseOwner.Promotion }
        counters.promotionSucceeded()
        changed()
        tryPhysicalDeleteLocked(songId)
        true
    }

    /** Promotion failed: back to READY, cached copy intact and playable (§16). */
    suspend fun failPromotion(songId: String, corrupt: Boolean = false): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        leases.releaseKind(songId) { it is LeaseOwner.Promotion }
        if (corrupt) {
            counters.promotionFailed(networkFallback = true)
            if (entry.state == ManagedState.PROMOTING) {
                entries.put(
                    entry.copy(
                        state = ManagedState.PENDING_DELETE,
                        deleteReason = DeleteReason.CORRUPT,
                        pendingSince = clock.nowMs(),
                    ),
                )
                counters.quarantined()
                changed()
                tryPhysicalDeleteLocked(songId)
                return@withLock true
            }
            return@withLock false
        }
        counters.promotionFailed(networkFallback = false)
        if (entry.state == ManagedState.PROMOTING) {
            entries.put(entry.copy(state = ManagedState.READY))
            changed()
        }
        true
    }

    /** Self-healing (§7): a bad managed file is quarantined, never auto-skipped past. */
    suspend fun quarantineCorrupt(songId: String): Boolean = mutex.withLock {
        val entry = entries.get(songId) ?: return@withLock false
        if (entry.state == ManagedState.PENDING_DELETE) return@withLock false
        entries.put(
            entry.copy(
                state = ManagedState.PENDING_DELETE,
                deleteReason = DeleteReason.CORRUPT,
                pendingSince = clock.nowMs(),
            ),
        )
        counters.quarantined()
        changed()
        tryPhysicalDeleteLocked(songId)
        true
    }

    // -- reconciliation (§11) ---------------------------------------------------------

    /**
     * Startup (background, never blocking playback) and periodic reconciliation.
     * In-flight files are never deleted (I7); periodic runs also skip files
     * younger than 10 minutes. Runs steps 1–7 of §11 under the store mutex.
     */
    suspend fun reconcile(startup: Boolean) {
        mutex.withLock {
            val now = clock.nowMs()
            val cfg = config()
            // 1. Empty tmp/ (startup), or only stale parts (periodic).
            for (part in fileOps.list(paths.tmpDir)) {
                if (isInFlight(part.name)) continue
                if (!startup && now - fileOps.lastModified(part) < IN_FLIGHT_GRACE_MS) continue
                if (fileOps.delete(part)) Unit
            }
            // 2–3. Orphans and stale rows.
            val rows = entries.all()
            val byFileName = rows.associateBy { it.fileName }
            var scannedBytes = 0L
            for (file in fileOps.list(paths.filesDir)) {
                scannedBytes += fileOps.length(file)
                if (isInFlight(file.name)) continue
                if (!startup && now - fileOps.lastModified(file) < IN_FLIGHT_GRACE_MS) continue
                val row = byFileName[file.name]
                when {
                    row == null -> {
                        if (fileOps.delete(file)) counters.orphan()
                    }
                    row.state == ManagedState.PENDING_DELETE -> Unit // physical pass below
                    fileOps.length(file) != row.sizeBytes -> {
                        // Wrong length: the row cannot be trusted (I1). Drop both.
                        counters.staleEntry()
                        entries.remove(row.songId)
                        fileOps.delete(file)
                    }
                    else -> Unit
                }
            }
            for (row in entries.all()) {
                if (row.state == ManagedState.READY || row.state == ManagedState.PROMOTING) {
                    val file = paths.fileFor(row)
                    if (!fileOps.exists(file) && !isInFlight(row.fileName)) {
                        counters.staleEntry()
                        entries.remove(row.songId)
                    }
                }
            }
            // 4. Resolve PROMOTING rows (§10 step 6).
            for (row in entries.all().filter { it.state == ManagedState.PROMOTING }) {
                if (downloadsCompleteVerified(row.songId)) {
                    entries.put(
                        row.copy(
                            state = ManagedState.PENDING_DELETE,
                            deleteReason = DeleteReason.PROMOTED,
                            pendingSince = now,
                        ),
                    )
                    leases.releaseKind(row.songId) { it is LeaseOwner.Promotion }
                } else {
                    entries.put(row.copy(state = ManagedState.READY))
                    leases.releaseKind(row.songId) { it is LeaseOwner.Promotion }
                }
            }
            // 5. Downloads win (D12).
            for (row in entries.all().filter { it.state == ManagedState.READY }) {
                if (downloadsCompleteVerified(row.songId)) {
                    entries.put(
                        row.copy(
                            state = ManagedState.PENDING_DELETE,
                            deleteReason = DeleteReason.DUPLICATE,
                            pendingSince = now,
                        ),
                    )
                }
            }
            // Physical deletes for everything pending (incl. startup's no-lease pass).
            for (id in entries.all().filter { it.state == ManagedState.PENDING_DELETE }.map { it.songId }) {
                val row = entries.get(id) ?: continue
                val due = startup || row.nextDeleteRetryAt <= now
                if (due) tryPhysicalDeleteLocked(id)
            }
            // 6. Expiry (clock guard), then capacity.
            if (now >= lastSweepAt) {
                lastSweepAt = now
                for (entry in entries.all()) {
                    if (entry.state == ManagedState.READY && entry.isExpired(now, cfg.retentionMs)) {
                        entries.put(
                            entry.copy(
                                state = ManagedState.PENDING_DELETE,
                                deleteReason = DeleteReason.EXPIRED,
                                pendingSince = now,
                            ),
                        )
                        counters.expired()
                    }
                }
            }
            markEvictionsLocked(cfg, excludeSongId = null)
            // 7. Drift between directory scan and rows.
            val rowsPhysical = entries.all().sumOf { it.sizeBytes }
            counters.drift(scannedBytes - rowsPhysical)
            changed()
        }
    }

    private fun changed() {
        onChanged?.invoke()
    }

    companion object {
        /** Capacity slack for files already pending physical deletion (§8). */
        const val PHYSICAL_SLACK_BYTES = 128L * 1024 * 1024
        /** Periodic reconciliation leaves younger files alone (just-committed race, §11). */
        const val IN_FLIGHT_GRACE_MS = 10 * 60_000L
    }
}
