package com.darkian.omnity.data.managed

/**
 * In-memory leases (D23): a song is in use while it has at least one owner.
 * Acquire and release are idempotent per owner. Process death drops every lease,
 * which is what makes startup reconciliation safe. Physical deletion only ever
 * happens with zero owners (invariant I3).
 */
class LeaseRegistry(private val counters: ManagedCounters? = null) {
    private val lock = Any()
    private val owners = HashMap<String, MutableSet<LeaseOwner>>()

    /** [added] is false when [owner] already held [songId]. */
    fun acquire(songId: String, owner: LeaseOwner): Boolean = synchronized(lock) {
        val set = owners.getOrPut(songId) { mutableSetOf() }
        val added = set.add(owner)
        if (added && set.size > 0) counters?.leaseHighWater(set.size)
        added
    }

    /** True when [songId] became unleased by this release. */
    fun release(songId: String, owner: LeaseOwner): Boolean = synchronized(lock) {
        val set = owners[songId] ?: return false
        set.remove(owner)
        if (set.isEmpty()) {
            owners.remove(songId)
            true
        } else false
    }

    /** Releases [owner] from every song; returns the songs that became unleased. */
    fun releaseOwnerEverywhere(owner: LeaseOwner): List<String> = synchronized(lock) {
        val freed = mutableListOf<String>()
        val it = owners.entries.iterator()
        while (it.hasNext()) {
            val (songId, set) = it.next()
            if (set.remove(owner) && set.isEmpty()) {
                it.remove()
                freed += songId
            }
        }
        freed
    }

    /** Releases every owner of [songId] matching [kind]; returns how many were released. */
    fun releaseKind(songId: String, kind: (LeaseOwner) -> Boolean): Int = synchronized(lock) {
        val set = owners[songId] ?: return 0
        val before = set.size
        set.removeAll(kind)
        if (set.isEmpty()) owners.remove(songId)
        before - set.size
    }

    /** Releases all Cast owners everywhere (Cast server stopped). */
    fun releaseAllCast(): List<String> {
        val freed = mutableListOf<String>()
        for (songId in snapshot().keys) {
            if (releaseKind(songId) { it is LeaseOwner.Cast } > 0 && !hasOwner(songId)) freed += songId
        }
        return freed
    }

    fun ownersOf(songId: String): Set<LeaseOwner> = synchronized(lock) {
        owners[songId]?.toSet().orEmpty()
    }

    fun hasOwner(songId: String): Boolean = synchronized(lock) { owners[songId]?.isNotEmpty() == true }

    fun snapshot(): Map<String, Set<LeaseOwner>> = synchronized(lock) {
        owners.mapValues { it.value.toSet() }
    }
}
