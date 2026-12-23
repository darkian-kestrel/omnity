package com.darkian.omnity.data.managed

import android.app.Application
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The dedicated database (§19A): this is a new database (schema version 1), so
 * the contract is fresh creation with all constraints, full round-trips, and
 * reopening an existing version-1 database — not a migration from a predecessor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SqliteEntryStoreTest {

    private fun entry(songId: String) = ManagedEntry(
        songId = songId,
        fileName = ManagedNames.fileName(songId, "webm"),
        sizeBytes = 4096,
        mimeType = "audio/webm",
        container = "webm",
        createdAt = 100L,
        lastPlayedAt = 200L,
        state = ManagedState.READY,
    )

    @Test fun `fresh database creates, round-trips and reopens at version 1`() {
        val dbFile = File(Files.createTempDirectory("manageddb").toFile(), "managed_cache.db")
        val store = SqliteEntryStore(dbFile)
        assertNull(store.get("a"))
        store.put(entry("a"))
        store.put(entry("b").copy(state = ManagedState.PENDING_DELETE, deleteReason = DeleteReason.EVICTED, pendingSince = 300L))
        assertEquals(entry("a"), store.get("a"))
        val pending = store.get("b")!!
        assertEquals(ManagedState.PENDING_DELETE, pending.state)
        assertEquals(DeleteReason.EVICTED, pending.deleteReason)
        assertEquals(300L, pending.pendingSince)
        assertEquals(2, store.all().size)

        // Replace and remove.
        store.put(entry("a").copy(lastPlayedAt = 999L))
        assertEquals(999L, store.get("a")!!.lastPlayedAt)
        store.remove("b")
        assertNull(store.get("b"))
        store.close()

        // Reopen the existing version-1 database: rows survive untouched.
        val reopened = SqliteEntryStore(dbFile)
        assertEquals(999L, reopened.get("a")!!.lastPlayedAt)
        assertEquals(1, reopened.all().size)
        reopened.close()
        assertTrue(dbFile.exists())
    }

    @Test fun `hostile ids round-trip as data, never as paths`() {
        val dbFile = File(Files.createTempDirectory("manageddb2").toFile(), "managed_cache.db")
        val store = SqliteEntryStore(dbFile)
        for (id in listOf("../x", "a'b", "ünïcödë", "x".repeat(1000))) {
            store.put(entry(id))
            assertEquals(id, store.get(id)!!.songId)
            assertTrue(store.get(id)!!.fileName.none { it == '/' || it == '\\' })
        }
        store.close()
    }
}
