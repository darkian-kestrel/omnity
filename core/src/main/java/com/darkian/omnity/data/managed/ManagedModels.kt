package com.darkian.omnity.data.managed

/** Lifecycle of one managed-cache entry (ticket §4). There is no DOWNLOADING row. */
enum class ManagedState { READY, PROMOTING, PENDING_DELETE }

/** Why an entry is pending deletion. Only [EXPIRED] and [EVICTED] may resurrect (D13). */
enum class DeleteReason { EXPIRED, EVICTED, USER, CLEARED, CORRUPT, PROMOTED, DUPLICATE }

/**
 * One cached song. [fileName] is relative (D22: a hash name, never derived from or
 * containing the raw song id); the id lives only in [songId].
 */
data class ManagedEntry(
    val songId: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val container: String,
    val createdAt: Long,
    val lastPlayedAt: Long,
    val state: ManagedState = ManagedState.READY,
    val deleteReason: DeleteReason? = null,
    val pendingSince: Long? = null,
    val deleteAttempts: Int = 0,
    val nextDeleteRetryAt: Long = 0L,
) {
    /** When this entry expires (D7): computed at read time, never stored. */
    fun expiresAt(retentionMs: Long): Long = lastPlayedAt + retentionMs
    fun isExpired(now: Long, retentionMs: Long): Boolean = now >= expiresAt(retentionMs)
}

/** Who keeps a managed file from physical deletion (D23). Acquire/release are idempotent per owner. */
sealed interface LeaseOwner {
    data object PlayerCurrent : LeaseOwner
    data object PlayerNext : LeaseOwner
    data class Cast(val sessionId: String) : LeaseOwner
    data class Promotion(val downloadId: String) : LeaseOwner
}

/** The settings-derived numbers the store reasons with. Capacity has one source (D9). */
data class ManagedConfig(
    val capacityBytes: Long,
    val retentionMs: Long,
    val enabled: Boolean = true,
    /** Free space that must remain after a fetch: `max(512 MB, 5% of volume)`. */
    val reserveBytes: Long = 512L * 1024 * 1024,
    /** Whether a fetch may run on a metered (mobile-data) network. */
    val allowMetered: Boolean = true,
) {
    /** D10: the largest single entry, `min(10% of capacity, 100 MB)`. */
    fun maxEntryBytes(): Long = minOf(capacityBytes / 10, 100L * 1024 * 1024)
}

/** Why admission refused a fetch (§5 step 1). Nothing was fetched in every case. */
enum class AdmitFail { DISABLED, UNKNOWN_SIZE, TOO_BIG, LOW_SPACE, NO_ROOM, PHYSICAL_FULL, PAUSED }

/** Bounded in-memory counters (§14). No URLs, cookies or tokens are ever counted or logged. */
class ManagedCounters {
    private val lock = Any()
    @Volatile var lookupsHit = 0L; private set
    @Volatile var lookupsMiss = 0L; private set
    @Volatile var lookupsExpired = 0L; private set
    @Volatile var lookupsStale = 0L; private set
    @Volatile var acquisitionsStarted = 0L; private set
    @Volatile var acquisitionsCommitted = 0L; private set
    /** Aborts by short reason ("403", "gate", "magic", …). */
    val acquisitionsAborted = LinkedHashMap<String, Long>()
    @Volatile var bytesFetched = 0L; private set
    @Volatile var evictions = 0L; private set
    @Volatile var expirations = 0L; private set
    @Volatile var staleEntries = 0L; private set
    @Volatile var orphanFiles = 0L; private set
    @Volatile var deferredDeletions = 0L; private set
    @Volatile var deferredOldestAgeMs = 0L; private set
    @Volatile var leaseHighWater = 0L; private set
    @Volatile var promotionsSuccess = 0L; private set
    @Volatile var promotionsFailure = 0L; private set
    @Volatile var promotionsNetworkFallback = 0L; private set
    @Volatile var corruptQuarantined = 0L; private set
    @Volatile var corruptRevalidatedOk = 0L; private set
    @Volatile var cachingPausedEvents = 0L; private set
    @Volatile var driftBytes = 0L; private set

    fun hit() = synchronized(lock) { lookupsHit++ }
    fun miss() = synchronized(lock) { lookupsMiss++ }
    fun expiredLookup() = synchronized(lock) { lookupsExpired++ }
    fun staleLookup() = synchronized(lock) { lookupsStale++ }
    fun started() = synchronized(lock) { acquisitionsStarted++ }
    fun committed(bytes: Long) = synchronized(lock) { acquisitionsCommitted++; bytesFetched += bytes }
    fun aborted(reason: String) = synchronized(lock) {
        acquisitionsAborted[reason] = (acquisitionsAborted[reason] ?: 0L) + 1
    }
    fun evicted() = synchronized(lock) { evictions++ }
    fun expired() = synchronized(lock) { expirations++ }
    fun staleEntry() = synchronized(lock) { staleEntries++ }
    fun orphan() = synchronized(lock) { orphanFiles++ }
    fun deferred(count: Int, oldestAgeMs: Long) = synchronized(lock) {
        deferredDeletions = count.toLong(); deferredOldestAgeMs = oldestAgeMs
    }
    fun leaseHighWater(mark: Int) = synchronized(lock) { if (mark > leaseHighWater) leaseHighWater = mark.toLong() }
    fun promotionSucceeded() = synchronized(lock) { promotionsSuccess++ }
    fun promotionFailed(networkFallback: Boolean) = synchronized(lock) {
        promotionsFailure++; if (networkFallback) promotionsNetworkFallback++
    }
    fun quarantined() = synchronized(lock) { corruptQuarantined++ }
    fun revalidatedOk() = synchronized(lock) { corruptRevalidatedOk++ }
    fun paused() = synchronized(lock) { cachingPausedEvents++ }
    fun drift(bytes: Long) = synchronized(lock) { driftBytes = bytes }

    fun snapshot(): ManagedCountersSnapshot = synchronized(lock) {
        ManagedCountersSnapshot(
            lookupsHit, lookupsMiss, lookupsExpired, lookupsStale,
            acquisitionsStarted, acquisitionsCommitted, HashMap(acquisitionsAborted), bytesFetched,
            evictions, expirations, staleEntries, orphanFiles,
            deferredDeletions, deferredOldestAgeMs, leaseHighWater,
            promotionsSuccess, promotionsFailure, promotionsNetworkFallback,
            corruptQuarantined, corruptRevalidatedOk, cachingPausedEvents, driftBytes,
        )
    }
}

/** An immutable copy of the counters, for the debug section of Cache Management. */
data class ManagedCountersSnapshot(
    val lookupsHit: Long, val lookupsMiss: Long, val lookupsExpired: Long, val lookupsStale: Long,
    val acquisitionsStarted: Long, val acquisitionsCommitted: Long,
    val acquisitionsAborted: Map<String, Long>, val bytesFetched: Long,
    val evictions: Long, val expirations: Long, val staleEntries: Long, val orphanFiles: Long,
    val deferredDeletions: Long, val deferredOldestAgeMs: Long, val leaseHighWater: Long,
    val promotionsSuccess: Long, val promotionsFailure: Long, val promotionsNetworkFallback: Long,
    val corruptQuarantined: Long, val corruptRevalidatedOk: Long, val cachingPausedEvents: Long,
    val driftBytes: Long,
)

/** What the Cache Management screen shows. Derived from queries, §4. */
data class ManagedStats(
    val logicalBytes: Long,
    val physicalBytes: Long,
    /** READY and PROMOTING rows only; PENDING_DELETE never appears in the UI. */
    val visibleEntries: List<ManagedEntry>,
)
