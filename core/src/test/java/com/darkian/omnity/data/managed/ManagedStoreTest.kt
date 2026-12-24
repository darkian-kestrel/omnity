package com.darkian.omnity.data.managed

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The managed-cache policy core (§§4–5, 8–9): state machine invariants I1–I7,
 * expiry/eviction/resurrection, leases and promotion, against fakes.
 */
class ManagedStoreTest {

    private fun seedReady(
        fixture: ManagedFixture,
        store: ManagedStore,
        songId: String,
        size: Int = 4096,
        qualifiedAt: Long = fixture.clock.nowValue,
        file: File? = null,
    ): ManagedEntry {
        val f = file ?: fixture.writeManagedFile(songId, size)
        val committed = runBlocking {
            store.commitReady(
                songId = songId,
                fileName = f.name,
                sizeBytes = f.length(),
                mimeType = "audio/webm",
                container = "webm",
                qualifiedAtMs = qualifiedAt,
            )
        }
        assertTrue("commit $songId", committed)
        return fixture.entryStore.get(songId)!!
    }

    @Test fun `commit then lookup hits and leases`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        seedReady(fixture, store, "songA")
        val hit = store.lookupAndAcquire("songA", LeaseOwner.PlayerCurrent)
        assertNotNull(hit)
        assertTrue(fixture.leases.hasOwner("songA"))
        assertEquals(1L, store.counters.snapshot().lookupsHit)
        assertNull(store.lookupAndAcquire("missing", LeaseOwner.PlayerCurrent))
        assertEquals(1L, store.counters.snapshot().lookupsMiss)
    }

    @Test fun `lookup rejects expired and stale without leasing`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        val entry = seedReady(fixture, store, "songA", qualifiedAt = fixture.clock.nowValue - fixture.configValue.retentionMs - 1)
        assertNull(store.lookupAndAcquire("songA", LeaseOwner.PlayerCurrent))
        assertFalse(fixture.leases.hasOwner("songA"))
        assertEquals(1L, store.counters.snapshot().lookupsExpired)

        val stale = seedReady(fixture, store, "songB")
        fixture.paths.fileFor(stale).writeBytes(ByteArray(12)) // wrong length
        assertNull(store.lookupAndAcquire("songB", LeaseOwner.PlayerCurrent))
        assertEquals(1L, store.counters.snapshot().lookupsStale)
        assertNotNull(entry)
    }

    @Test fun `touch moves lastPlayedAt immediately`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        seedReady(fixture, store, "songA", qualifiedAt = 100L)
        assertTrue(store.touch("songA", 500L))
        assertEquals(500L, fixture.entryStore.get("songA")!!.lastPlayedAt)
        assertFalse(store.touch("missing", 500L))
    }

    @Test fun `expiry boundary and retroactive retention`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        seedReady(fixture, store, "songA", qualifiedAt = fixture.clock.nowValue)
        // One ms before expiry: still hit. At expiry: expired (>=).
        val justBefore = fixture.clock.nowValue + fixture.configValue.retentionMs - 1
        assertTrue(justBefore + 1 >= fixture.clock.nowValue + fixture.configValue.retentionMs)
        fixture.clock.advance(fixture.configValue.retentionMs - 1)
        assertNotNull(store.lookupAndAcquire("songA", LeaseOwner.PlayerCurrent))
        fixture.leases.release("songA", LeaseOwner.PlayerCurrent)
        fixture.clock.advance(1)
        assertNull(store.lookupAndAcquire("songA", LeaseOwner.PlayerCurrent))
        // Retroactive: shorten retention, the entry expires now; lengthen, it lives again.
        fixture.configValue = fixture.configValue.copy(retentionMs = 1L)
        assertNull(store.lookup("songA"))
        fixture.configValue = fixture.configValue.copy(retentionMs = 365L * 24 * 60 * 60 * 1000)
        assertNotNull(store.lookup("songA"))
    }

    @Test fun `clock backwards skips the expiry sweep`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        seedReady(fixture, store, "songA", qualifiedAt = fixture.clock.nowValue - fixture.configValue.retentionMs - 1)
        // Hold a lease so the sweep marks the row pending instead of deleting it outright.
        fixture.leases.acquire("songA", LeaseOwner.PlayerCurrent)
        assertEquals(1, store.sweepExpired())
        assertEquals(ManagedState.PENDING_DELETE, fixture.entryStore.get("songA")?.state)
        fixture.leases.release("songA", LeaseOwner.PlayerCurrent)
        // Entry resurrects, clock goes backwards, sweep must skip.
        assertTrue(store.resurrect("songA", fixture.clock.nowValue))
        fixture.clock.nowValue -= 86_400_000L
        assertEquals(0, store.sweepExpired())
        assertEquals(ManagedState.READY, fixture.entryStore.get("songA")!!.state)
    }

    @Test fun `eviction is LRU by lastPlayedAt and skips leased and promoting`() = runBlocking {
        val fixture = ManagedFixture(
            configValue = ManagedConfig(capacityBytes = 12288, retentionMs = 7L * 24 * 60 * 60 * 1000, reserveBytes = 0),
        )
        val store = fixture.store()
        val now = fixture.clock.nowValue
        seedReady(fixture, store, "old", qualifiedAt = now - 3000)
        seedReady(fixture, store, "mid", qualifiedAt = now - 2000)
        seedReady(fixture, store, "new", qualifiedAt = now - 1000)
        // 'old' is leased (playing): eviction must take 'mid' first, never 'old'.
        fixture.leases.acquire("old", LeaseOwner.PlayerCurrent)
        assertNotNull(store.beginPromotion("new", "dl1"))
        fixture.clock.advance(10L)
        // Commit a fourth song over capacity (4*4096 > 8192): victims are unleased READY LRU.
        seedReady(fixture, store, "over", qualifiedAt = fixture.clock.nowValue)
        assertEquals(ManagedState.READY, fixture.entryStore.get("old")!!.state)
        assertEquals(ManagedState.PENDING_DELETE, fixture.entryStore.get("mid")!!.state)
        assertEquals(DeleteReason.EVICTED, fixture.entryStore.get("mid")!!.deleteReason)
        assertEquals(ManagedState.PROMOTING, fixture.entryStore.get("new")!!.state)
        // Logical stats equal the sum of visible rows (I-stats, §16).
        val stats = store.stats()
        val visibleSum = stats.visibleEntries.sumOf { it.sizeBytes }
        assertEquals(visibleSum, stats.logicalBytes)
    }

    @Test fun `admission refuses infeasible, oversize and unknown`() = runBlocking {
        val fixture = ManagedFixture(
            configValue = ManagedConfig(capacityBytes = 8192, retentionMs = 1000, reserveBytes = 0),
        )
        val store = fixture.store()
        assertEquals(AdmitFail.UNKNOWN_SIZE, store.admit("a", 0))
        assertEquals(AdmitFail.TOO_BIG, store.admit("a", 100L * 1024 * 1024)) // > min(10%,100MB)=819
        assertNull(store.admit("a", 819))
        // Fill capacity with leased entries: nothing evictable, admission fails before any fetch.
        seedReady(fixture, store, "leased1", size = 4096)
        seedReady(fixture, store, "leased2", size = 4096)
        fixture.leases.acquire("leased1", LeaseOwner.PlayerCurrent)
        fixture.leases.acquire("leased2", LeaseOwner.PlayerCurrent)
        assertEquals(AdmitFail.NO_ROOM, store.admit("c", 819))
        // Unlease: the same admission now fits by evicting LRU.
        fixture.leases.release("leased1", LeaseOwner.PlayerCurrent)
        fixture.leases.release("leased2", LeaseOwner.PlayerCurrent)
        assertNull(store.admit("c", 819))
    }

    @Test fun `physical delete waits for the last lease`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        val entry = seedReady(fixture, store, "songA")
        val file = fixture.paths.fileFor(entry)
        fixture.leases.acquire("songA", LeaseOwner.PlayerCurrent)
        fixture.leases.acquire("songA", LeaseOwner.Cast("s1"))
        assertFalse(store.deleteUser("songA")) // logical delete at once; physical returns false while leased…
        assertEquals(ManagedState.PENDING_DELETE, fixture.entryStore.get("songA")!!.state)
        assertTrue(file.exists()) // …but the file waits (I3)
        assertFalse(store.tryPhysicalDelete("songA"))
        fixture.leases.release("songA", LeaseOwner.PlayerCurrent)
        assertFalse(store.tryPhysicalDelete("songA")) // Cast owner remains, independent (case 14)
        assertTrue(file.exists())
        fixture.leases.release("songA", LeaseOwner.Cast("s1"))
        assertTrue(store.tryPhysicalDelete("songA"))
        assertFalse(file.exists())
        assertNull(fixture.entryStore.get("songA"))
    }

    @Test fun `resurrection only for expired or evicted with an intact file`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()

        fun pending(reason: DeleteReason, songId: String): ManagedEntry {
            val e = seedReady(fixture, store, songId)
            fixture.leases.acquire(songId, LeaseOwner.PlayerCurrent) // hold the file
            runBlocking { store.markPending(songId, reason) }
            fixture.leases.release(songId, LeaseOwner.PlayerCurrent)
            return fixture.entryStore.get(songId)!!
        }

        val expired = pending(DeleteReason.EXPIRED, "exp")
        assertTrue(store.resurrect("exp", fixture.clock.nowValue))
        assertEquals(ManagedState.READY, fixture.entryStore.get("exp")!!.state)
        assertEquals(fixture.clock.nowValue, fixture.entryStore.get("exp")!!.lastPlayedAt)

        for (reason in listOf(DeleteReason.USER, DeleteReason.CLEARED, DeleteReason.CORRUPT, DeleteReason.PROMOTED, DeleteReason.DUPLICATE)) {
            val id = "r-$reason"
            pending(reason, id)
            assertFalse("resurrect refused for $reason", store.resurrect(id, fixture.clock.nowValue))
        }

        // Corrupt file (wrong length) refuses even for EVICTED.
        val evicted = pending(DeleteReason.EVICTED, "ev")
        fixture.paths.fileFor(evicted).writeBytes(ByteArray(10))
        assertFalse(store.resurrect("ev", fixture.clock.nowValue))

        // A complete download refuses (D13/D12).
        pending(DeleteReason.EXPIRED, "dup")
        fixture.downloadsComplete = { it == "dup" }
        assertFalse(store.resurrect("dup", fixture.clock.nowValue))
    }

    @Test fun `promotion lifecycle keeps the cached copy on failure`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        val entry = seedReady(fixture, store, "songA")
        val promoting = store.beginPromotion("songA", "dl9")!!
        assertEquals(ManagedState.PROMOTING, promoting.state)
        // I4: user delete, clear and eviction refuse PROMOTING rows.
        assertFalse(runBlocking { store.deleteUser("songA").let { fixture.entryStore.get("songA")!!.state == ManagedState.PENDING_DELETE } })
        assertEquals(ManagedState.PROMOTING, fixture.entryStore.get("songA")!!.state)
        // Failure: back to READY, playable, file intact.
        assertTrue(store.failPromotion("songA"))
        assertEquals(ManagedState.READY, fixture.entryStore.get("songA")!!.state)
        assertNotNull(store.lookupAndAcquire("songA", LeaseOwner.PlayerCurrent))
        fixture.leases.release("songA", LeaseOwner.PlayerCurrent)
        // Success path used after Downloads verifies: pending PROMOTED, file gone when unleased.
        assertNotNull(store.beginPromotion("songA", "dl10"))
        assertTrue(store.completePromotion("songA"))
        // Promotion lease released and no other owners: the copy is physically gone.
        assertFalse(fixture.paths.fileFor(entry).exists())
        assertNull(fixture.entryStore.get("songA"))
        assertEquals(1L, store.counters.snapshot().promotionsSuccess)
    }

    @Test fun `clear all skips promoting and marks the rest`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        seedReady(fixture, store, "a")
        seedReady(fixture, store, "b")
        seedReady(fixture, store, "c")
        assertNotNull(store.beginPromotion("c", "dl1"))
        assertEquals(2, store.clearAll())
        assertEquals(ManagedState.PENDING_DELETE, fixture.entryStore.get("a")!!.state)
        assertEquals(DeleteReason.CLEARED, fixture.entryStore.get("a")!!.deleteReason)
        assertEquals(ManagedState.PROMOTING, fixture.entryStore.get("c")!!.state)
        assertEquals(listOf("c"), store.stats().visibleEntries.map { it.songId })
    }

    @Test fun `failed physical deletes retry and are counted`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        val entry = seedReady(fixture, store, "songA")
        fixture.fileOps.failDeleteNames += entry.fileName
        assertFalse(store.deleteUser("songA"))
        val row = fixture.entryStore.get("songA")!!
        assertEquals(1, row.deleteAttempts)
        assertTrue(row.nextDeleteRetryAt > fixture.clock.nowValue)
        fixture.fileOps.failDeleteNames.clear()
        assertTrue(store.tryPhysicalDelete("songA"))
        assertNull(fixture.entryStore.get("songA"))
    }

    @Test fun `commit refuses when the song entered Downloads meanwhile`() = runBlocking {
        val fixture = ManagedFixture()
        val store = fixture.store()
        fixture.downloadsComplete = { it == "songA" }
        val file = fixture.writeManagedFile("songA")
        val committed = store.commitReady("songA", file.name, file.length(), "audio/webm", "webm", fixture.clock.nowValue)
        assertFalse(committed) // caller compensates by deleting the renamed file (§5)
        assertNull(fixture.entryStore.get("songA"))
    }

    @Test fun `commit evicts inside the same transaction`() = runBlocking {
        val fixture = ManagedFixture(
            configValue = ManagedConfig(capacityBytes = 8192, retentionMs = 1000, reserveBytes = 0),
        )
        val store = fixture.store()
        seedReady(fixture, store, "a", qualifiedAt = fixture.clock.nowValue - 2000)
        seedReady(fixture, store, "b", qualifiedAt = fixture.clock.nowValue - 1000)
        seedReady(fixture, store, "c", qualifiedAt = fixture.clock.nowValue)
        // 3 files x 4096 > 8192 capacity: exactly the oldest was marked in c's transaction.
        assertEquals(ManagedState.PENDING_DELETE, fixture.entryStore.get("a")!!.state)
        assertEquals(ManagedState.READY, fixture.entryStore.get("b")!!.state)
        assertEquals(ManagedState.READY, fixture.entryStore.get("c")!!.state)
        assertTrue(store.stats().logicalBytes <= 8192)
    }
}
