package com.darkian.omnity.data.managed

/**
 * Row storage for the managed cache. All methods are synchronous and are called
 * under the store mutex (I6); the production implementation is SQLite
 * ([SqliteEntryStore]), tests use a fake. The store — not the implementations —
 * owns every state transition.
 */
interface EntryStore {
    fun get(songId: String): ManagedEntry?
    /** Insert or replace the row for [entry]'s song. */
    fun put(entry: ManagedEntry)
    fun remove(songId: String)
    fun all(): List<ManagedEntry>
    fun close() {}
}
