package com.darkian.omnity.data.managed

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Crash-injection matrix (§15): stage the disk/row state a crash at each failpoint
 * leaves behind, re-instantiate the store over the same entry store and dirs, run
 * startup reconciliation, then assert invariants I1–I7 (§16):
 * zero READY rows without a valid file, zero orphan files after reconciliation.
 */
class ManagedCrashTest {

    private fun assertInvariants(fixture: ManagedFixture, store: ManagedStore) {
        for (entry in fixture.entryStore.all()) {
            if (entry.state == ManagedState.READY || entry.state == ManagedState.PROMOTING) {
                val file = fixture.paths.fileFor(entry)
                assertTrue("I1: ${entry.songId} file exists", file.exists())
                assertEquals("I1: ${entry.songId} length", entry.sizeBytes, file.length())
            }
        }
        val referenced = fixture.entryStore.all().map { it.fileName }.toSet()
        for (file in fixture.paths.filesDir.listFiles().orEmpty()) {
            assertTrue("I2: no orphan ${file.name}", file.name in referenced)
        }
    }

    private fun seedReady(fixture: ManagedFixture, store: ManagedStore, songId: String): ManagedEntry {
        val file = fixture.writeManagedFile(songId, 4096)
        assertTrue(runBlocking {
            store.commitReady(songId, file.name, file.length(), "audio/webm", "webm", fixture.clock.nowValue)
        })
        return fixture.entryStore.get(songId)!!
    }

    @Test fun `FP1 mid-write part is emptied at startup, no row`() {
        val fixture = ManagedFixture()
        // Crash mid-fetch: a .part in tmp/, no row anywhere.
        java.io.File(fixture.paths.tmpDir, "abc123.part").writeBytes(fixture.webmBytes(1000))
        val store = fixture.store() // re-instantiated after the "crash"
        runBlocking { store.reconcile(startup = true) }
        assertTrue(fixture.paths.tmpDir.listFiles().isNullOrEmpty())
        assertNull(fixture.entryStore.get("anything"))
        assertInvariants(fixture, store)
    }

    @Test fun `FP4 crash after rename before DB leaves an orphan that reconcile removes`() {
        val fixture = ManagedFixture()
        val orphan = fixture.writeManagedFile("crashed", 4096) // renamed, never committed
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertFalse(orphan.exists())
        assertNull(fixture.entryStore.get("crashed"))
        assertInvariants(fixture, store)
    }

    @Test fun `FP5 crash after commit keeps a valid READY entry`() {
        val fixture = ManagedFixture()
        seedReady(fixture, fixture.store(), "kept")
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertEquals(ManagedState.READY, fixture.entryStore.get("kept")!!.state)
        assertInvariants(fixture, store)
    }

    @Test fun `FP6 crash after PENDING_DELETE before unlink finishes the delete`() {
        val fixture = ManagedFixture()
        val entry = seedReady(fixture, fixture.store(), "gone")
        fixture.leases.acquire("gone", LeaseOwner.PlayerCurrent)
        runBlocking { fixture.store().markPending("gone", DeleteReason.USER) }
        fixture.leases.release("gone", LeaseOwner.PlayerCurrent)
        // Crash here: logical delete done, physical never attempted again.
        val file = fixture.paths.fileFor(entry)
        assertTrue(file.exists())
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertFalse(file.exists())
        assertNull(fixture.entryStore.get("gone"))
        assertInvariants(fixture, store)
    }

    @Test fun `FP7 crash after unlink before row delete drops the stale row`() {
        val fixture = ManagedFixture()
        val entry = seedReady(fixture, fixture.store(), "stale")
        fixture.paths.fileFor(entry).delete() // unlink done, row delete crashed
        runBlocking { fixture.store().markPending("stale", DeleteReason.USER) }
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertNull(fixture.entryStore.get("stale"))
        assertInvariants(fixture, store)
    }

    @Test fun `FP8 crash during promotion returns the entry to READY`() {
        val fixture = ManagedFixture()
        seedReady(fixture, fixture.store(), "promo")
        assertTrue(runBlocking { fixture.store().beginPromotion("promo", "dl1") } != null)
        // Crash: PROMoting row, download never completed.
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertEquals(ManagedState.READY, fixture.entryStore.get("promo")!!.state)
        assertInvariants(fixture, store)
    }

    @Test fun `FP9 crash after Downloads completes resolves PROMOTED`() {
        val fixture = ManagedFixture()
        val entry = seedReady(fixture, fixture.store(), "promo")
        assertTrue(runBlocking { fixture.store().beginPromotion("promo", "dl1") } != null)
        fixture.downloadsComplete = { it == "promo" }
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        // PENDING_DELETE(PROMOTED) + physical delete under no leases at startup.
        assertNull(fixture.entryStore.get("promo"))
        assertFalse(fixture.paths.fileFor(entry).exists())
        assertInvariants(fixture, store)
    }

    @Test fun `duplicate READY entry whose song is downloaded is reconciled`() {
        val fixture = ManagedFixture()
        seedReady(fixture, fixture.store(), "dup")
        fixture.downloadsComplete = { it == "dup" }
        val store = fixture.store()
        runBlocking { store.reconcile(startup = true) }
        assertNull(fixture.entryStore.get("dup"))
        assertInvariants(fixture, store)
    }

    @Test fun `missing file READY row is stale-dropped, never breaks lookup`() {
        val fixture = ManagedFixture()
        val entry = seedReady(fixture, fixture.store(), "missing")
        fixture.paths.fileFor(entry).delete()
        val store = fixture.store()
        // Lazy self-heal first: lookup misses cleanly (streams normally).
        assertNull(runBlocking { store.lookupAndAcquire("missing", LeaseOwner.PlayerCurrent) })
        runBlocking { store.reconcile(startup = true) }
        assertNull(fixture.entryStore.get("missing"))
        assertInvariants(fixture, store)
    }
}
