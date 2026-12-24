package com.darkian.omnity.data.managed

import com.darkian.omnity.data.settings.LibrarySettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leases (D23, case 14), file naming (D22, case 13) and settings back-compat (case 23). */
class ManagedSettingsNamesTest {

    @Test fun `leases are idempotent per owner and independent across owners`() {
        val leases = LeaseRegistry()
        assertTrue(leases.acquire("a", LeaseOwner.PlayerCurrent))
        assertFalse(leases.acquire("a", LeaseOwner.PlayerCurrent)) // idempotent
        assertTrue(leases.acquire("a", LeaseOwner.PlayerNext))
        assertTrue(leases.acquire("a", LeaseOwner.Cast("s1")))
        assertTrue(leases.acquire("a", LeaseOwner.Cast("s2")))
        assertEquals(4, leases.ownersOf("a").size)
        assertFalse(leases.release("a", LeaseOwner.PlayerCurrent)) // others remain
        assertTrue(leases.hasOwner("a"))
        val freed = leases.releaseOwnerEverywhere(LeaseOwner.Cast("s1"))
        assertTrue(freed.isEmpty())
        leases.release("a", LeaseOwner.PlayerNext)
        leases.release("a", LeaseOwner.Cast("s2"))
        assertFalse(leases.hasOwner("a"))
        // Releasing a missing lease is a no-op.
        assertFalse(leases.release("a", LeaseOwner.PlayerCurrent))
    }

    @Test fun `release all cast frees only cast owners`() {
        val leases = LeaseRegistry()
        leases.acquire("a", LeaseOwner.Cast("s1"))
        leases.acquire("b", LeaseOwner.Cast("s1"))
        leases.acquire("b", LeaseOwner.PlayerCurrent)
        assertEquals(listOf("a"), leases.releaseAllCast())
        assertTrue(leases.hasOwner("b"))
    }

    @Test fun `hostile song ids produce safe hash names inside the directory`() {
        for (id in listOf("../x", "..\\y", "a/b/c", "song with spaces", "ünïcödë-🎵", "x".repeat(5000), "", ".", "..")) {
            val name = ManagedNames.fileName(id, "webm")
            assertTrue("no separators in $name", '/' !in name && '\\' !in name)
            assertFalse("no traversal in $name", name.contains(".."))
            assertEquals(32 + 1 + 4, name.length)
            assertTrue(name.endsWith(".webm"))
        }
        // The id is not recoverable from, nor embedded in, the file name (D22).
        assertFalse(ManagedNames.fileName("../secret-song", "webm").contains("secret"))
        // Distinct ids, distinct names.
        assertTrue(ManagedNames.fileName("one", "webm") != ManagedNames.fileName("two", "webm"))
        // Extension sanitization.
        assertEquals("webm", ManagedNames.sanitizeExt("WEBM"))
        assertEquals("etc", ManagedNames.sanitizeExt("../../etc")) // separators stripped, token safe
        assertEquals("bin", ManagedNames.sanitizeExt("///..."))
        assertEquals("m4a", ManagedNames.extensionOf(ManagedNames.fileName("x", "m4a")))
    }

    @Test fun `container sniffing recognizes the fetched formats`() {
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0)
        assertEquals("webm", ManagedNames.sniff(ebml)?.ext)
        val mp4 = ByteArray(12).also { it[4] = 'f'.code.toByte(); it[5] = 't'.code.toByte(); it[6] = 'y'.code.toByte(); it[7] = 'p'.code.toByte() }
        assertEquals("m4a", ManagedNames.sniff(mp4)?.ext)
        assertEquals("audio/mp4", ManagedNames.sniff(mp4)?.mimeType)
        assertEquals("ogg", ManagedNames.sniff("OggSxxxx".toByteArray())?.ext)
        assertEquals("flac", ManagedNames.sniff("fLaCxxxx".toByteArray())?.ext)
        assertEquals("mp3", ManagedNames.sniff("ID3xxxx".toByteArray())?.ext)
        assertNull(ManagedNames.sniff("not audio at all".toByteArray()))
        assertNull(ManagedNames.sniff(ByteArray(0)))
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test fun `new managed settings default on for old JSON`() {
        val defaults = json.decodeFromString(LibrarySettings.serializer(), "{}")
        assertTrue(defaults.autoCacheMusic)
        assertEquals(7, defaults.musicCacheRetentionDays)
        assertFalse(defaults.cacheOnMobileData)
        assertEquals(256, defaults.songCacheMb)

        // Old exported JSON without the new keys loads with defaults (case 23).
        val old = json.decodeFromString(
            LibrarySettings.serializer(),
            """{"songCacheMb":512,"downloadWifiOnly":false}""",
        )
        assertEquals(512, old.songCacheMb)
        assertTrue(old.autoCacheMusic)
        assertEquals(7, old.musicCacheRetentionDays)
        assertFalse(old.cacheOnMobileData)
    }

    @Test fun `managed settings round trip`() {
        val custom = LibrarySettings(
            songCacheMb = 1024,
            autoCacheMusic = false,
            musicCacheRetentionDays = 30,
            cacheOnMobileData = true,
        )
        val encoded = json.encodeToString(LibrarySettings.serializer(), custom)
        assertEquals(custom, json.decodeFromString(LibrarySettings.serializer(), encoded))
    }

    @Test fun `capacity is the one existing setting`() {
        // D9: max entry derives from songCacheMb-derived capacity, one source of truth.
        val cfg = ManagedConfig(capacityBytes = 256L * 1024 * 1024, retentionMs = 0)
        assertEquals(256L * 1024 * 1024 / 10, cfg.maxEntryBytes()) // 10% of 256 MB
        val huge = ManagedConfig(capacityBytes = 8L * 1024 * 1024 * 1024, retentionMs = 0)
        assertEquals(100L * 1024 * 1024, huge.maxEntryBytes()) // capped at 100 MB
    }
}
