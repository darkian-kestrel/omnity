package com.darkian.omnity.data.managed

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * The dedicated managed-cache database (D2): `noBackupFilesDir/managed_cache.db`,
 * schema version 1, one table. Not the main DB, never exported, wipeable on its
 * own. There is no predecessor version to migrate from (§19A): fresh creation is
 * tested, and every later version gets a migration test when it is introduced.
 *
 * Framework SQLite is used directly — the app has no Room/sqlite dependency to
 * reuse, and this keeps the store's surface to [EntryStore] only.
 */
class SqliteEntryStore(private val dbFile: File) : EntryStore {

    private val lock = Any()
    private var db: SQLiteDatabase? = null

    private fun open(): SQLiteDatabase = synchronized(lock) {
        db ?: run {
            dbFile.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).also { opened ->
                opened.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS managed_cache_entry (
                        songId TEXT PRIMARY KEY,
                        fileName TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        mimeType TEXT NOT NULL,
                        container TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        lastPlayedAt INTEGER NOT NULL,
                        state TEXT NOT NULL,
                        deleteReason TEXT,
                        pendingSince INTEGER,
                        deleteAttempts INTEGER NOT NULL DEFAULT 0,
                        nextDeleteRetryAt INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                opened.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_managed_state ON managed_cache_entry(state)",
                )
                if (opened.version < SCHEMA_VERSION) opened.version = SCHEMA_VERSION
                db = opened
            }
        }
    }

    override fun get(songId: String): ManagedEntry? = synchronized(lock) {
        open().query(
            TABLE, COLUMNS, "songId = ?", arrayOf(songId), null, null, null, "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.toEntry() else null
        }
    }

    override fun put(entry: ManagedEntry) {
        synchronized(lock) {
            val values = android.content.ContentValues().apply {
                put("songId", entry.songId)
                put("fileName", entry.fileName)
                put("sizeBytes", entry.sizeBytes)
                put("mimeType", entry.mimeType)
                put("container", entry.container)
                put("createdAt", entry.createdAt)
                put("lastPlayedAt", entry.lastPlayedAt)
                put("state", entry.state.name)
                put("deleteReason", entry.deleteReason?.name)
                if (entry.pendingSince == null) putNull("pendingSince") else put("pendingSince", entry.pendingSince)
                put("deleteAttempts", entry.deleteAttempts)
                put("nextDeleteRetryAt", entry.nextDeleteRetryAt)
            }
            open().insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    override fun remove(songId: String) {
        synchronized(lock) {
            open().delete(TABLE, "songId = ?", arrayOf(songId))
        }
    }

    override fun all(): List<ManagedEntry> = synchronized(lock) {
        val out = mutableListOf<ManagedEntry>()
        open().query(TABLE, COLUMNS, null, null, null, null, "songId").use { cursor ->
            while (cursor.moveToNext()) out += cursor.toEntry()
        }
        out
    }

    override fun close() {
        synchronized(lock) {
            db?.close()
            db = null
        }
    }

    private fun android.database.Cursor.toEntry(): ManagedEntry {
        fun string(name: String): String? {
            val i = getColumnIndex(name)
            return if (i < 0 || isNull(i)) null else getString(i)
        }
        fun long(name: String): Long {
            val i = getColumnIndex(name)
            return if (i < 0 || isNull(i)) 0L else getLong(i)
        }
        fun int(name: String): Int = long(name).toInt()
        return ManagedEntry(
            songId = string("songId").orEmpty(),
            fileName = string("fileName").orEmpty(),
            sizeBytes = long("sizeBytes"),
            mimeType = string("mimeType").orEmpty(),
            container = string("container").orEmpty(),
            createdAt = long("createdAt"),
            lastPlayedAt = long("lastPlayedAt"),
            state = runCatching { ManagedState.valueOf(string("state").orEmpty()) }
                .getOrDefault(ManagedState.PENDING_DELETE),
            deleteReason = string("deleteReason")?.let { runCatching { DeleteReason.valueOf(it) }.getOrNull() },
            pendingSince = getColumnIndex("pendingSince").takeIf { it >= 0 && !isNull(it) }?.let { long("pendingSince") },
            deleteAttempts = int("deleteAttempts"),
            nextDeleteRetryAt = long("nextDeleteRetryAt"),
        )
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val TABLE = "managed_cache_entry"
        private val COLUMNS = arrayOf(
            "songId", "fileName", "sizeBytes", "mimeType", "container",
            "createdAt", "lastPlayedAt", "state", "deleteReason", "pendingSince",
            "deleteAttempts", "nextDeleteRetryAt",
        )
    }
}
