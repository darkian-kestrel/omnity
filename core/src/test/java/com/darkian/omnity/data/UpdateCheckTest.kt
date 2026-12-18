package com.darkian.omnity.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun comparesNumberByNumber() {
        assertTrue(UpdateCheck.isNewer("1.10", "1.9"))
        assertTrue(UpdateCheck.isNewer("2.0.1", "2.0"))
        assertFalse(UpdateCheck.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateCheck.isNewer("0.9", "1.0"))
    }

    private val release = Json.parseToJsonElement(
        """
        {"tag_name":"omnity-v0.3.0","html_url":"https://github.com/darkian-studio/releases/releases/tag/omnity-v0.3.0","body":"Notes",
         "assets":[
          {"name":"Omnity-v0.3.0-armeabi-v7a.apk","browser_download_url":"https://x/v7a.apk","size":9000000},
          {"name":"Omnity-v0.3.0-arm64-v8a.apk","browser_download_url":"https://x/arm64.apk","size":9300000},
          {"name":"Omnity-v0.3.0-universal.apk","browser_download_url":"https://x/universal.apk","size":11800000},
          {"name":"SHA256SUMS.txt","browser_download_url":"https://x/sums","size":300}
         ]}
        """,
    ).jsonObject

    @Test fun picksTheApkForThePhonesProcessor() {
        val r = UpdateCheck.parse(release, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!
        assertEquals("0.3.0", r.version)
        assertEquals("Omnity-v0.3.0-arm64-v8a.apk", r.apk?.name)
        assertEquals(9_300_000L, r.apk?.bytes)
        assertEquals("SHA256SUMS.txt", r.sums?.name)
        assertEquals("Notes", r.notes)
    }

    @Test fun fallsBackToUniversal() {
        assertEquals("Omnity-v0.3.0-universal.apk", UpdateCheck.parse(release, listOf("riscv64"))?.apk?.name)
    }

    @Test fun readsTheVersionFromAnApkName() {
        assertEquals("0.5.0", Updater.versionOf("Omnity-v0.5.0-arm64-v8a.apk"))
        assertEquals("0.4.10", Updater.versionOf("Omnity-v0.4.10-universal.apk"))
        assertEquals("1.2", Updater.versionOf("Omnity-v1.2-x86_64.apk"))
        assertEquals("1.2.0", Updater.versionOf("Omnity-v1.2.0-arm64-v8a.apk"))
        assertNull(Updater.versionOf("Omnity-TV-v1.2.0.apk"))
        assertNull(Updater.versionOf("Omnity-v0.5.0-arm64-v8a.apk.part"))
        assertNull(Updater.versionOf("notes.txt"))
    }

    @Test fun readsSha256sumOutput() {
        val sums = """
            0f1e2d3c  Omnity-v0.3.0-arm64-v8a.apk
            aabbccdd *Omnity-v0.3.0-universal.apk
        """.trimIndent()
        assertEquals("0f1e2d3c", Updater.expectedSum(sums, "Omnity-v0.3.0-arm64-v8a.apk"))
        assertEquals("aabbccdd", Updater.expectedSum(sums, "Omnity-v0.3.0-universal.apk"))
        assertNull(Updater.expectedSum(sums, "Omnity-v0.3.0-x86_64.apk"))
    }

    @Test fun readsTheNewestOmnityReleaseFromAFeed() {
        val r = UpdateCheck.fromTagUrl("https://github.com/darkian-studio/releases/releases/tag/omnity-v1.2.0", listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("1.2.0", r.version)
        assertEquals("Omnity-v1.2.0-arm64-v8a.apk", r.apk?.name)
        assertEquals("https://github.com/darkian-studio/releases/releases/download/omnity-v1.2.0/Omnity-v1.2.0-arm64-v8a.apk", r.apk?.url)
        assertEquals("https://github.com/darkian-studio/releases/releases/download/omnity-v1.2.0/SHA256SUMS.txt", r.sums?.url)
        // A processor releases have no APK of their own for gets the universal one.
        assertEquals("Omnity-v1.2.0-universal.apk", UpdateCheck.fromTagUrl("https://github.com/darkian-studio/releases/releases/tag/omnity-v1.2.0", listOf("riscv64"))!!.apk?.name)
        // No Omnity release named: null (other apps share the mirror).
        assertNull(UpdateCheck.fromTagUrl("https://github.com/darkian-studio/releases/releases", listOf("arm64-v8a")))
        assertNull(UpdateCheck.fromTagUrl("https://github.com/darkian-studio/releases/releases/tag/v1.0.0-beta.9", listOf("arm64-v8a")))
    }

    @Test fun picksTheNewestOmnityReleaseFromTheMirrorList() {
        // The mirror carries other apps' releases too (a Darkian Studio apk
        // named v9.9.9): only omnity-v tags count, newest version wins.
        val list = """
            [{"tag_name":"v9.9.9","assets":[{"name":"darkian-studio-v9.9.9.apk","browser_download_url":"https://x/ds.apk","size":1}]},
             {"tag_name":"omnity-v1.2.0","html_url":"https://m/omnity-v1.2.0","body":"old","assets":[{"name":"Omnity-v1.2.0-arm64-v8a.apk","browser_download_url":"https://x/old.apk","size":2}]},
             {"tag_name":"omnity-v1.10.0","html_url":"https://m/omnity-v1.10.0","body":"new","assets":[{"name":"Omnity-v1.10.0-arm64-v8a.apk","browser_download_url":"https://x/new.apk","size":3}]}]
        """.trimIndent()
        val r = UpdateCheck.parseList(list, listOf("arm64-v8a"))!!
        assertEquals("1.10.0", r.version)
        assertEquals("https://x/new.apk", r.apk?.url)
        // Nothing Omnity-shaped, or not JSON at all: no release.
        assertNull(UpdateCheck.parseList("""[{"tag_name":"v1.0.0"}]""", listOf("arm64-v8a")))
        assertNull(UpdateCheck.parseList("not json", listOf("arm64-v8a")))
    }
}
