package com.darkian.omnity.data.managed

import java.security.MessageDigest

/**
 * File naming and container sniffing for the managed store (D22, §5 step 3).
 * A file name is the first 32 hex chars of SHA-256(songId) plus the extension of
 * the container actually fetched — the raw id never reaches a path.
 */
object ManagedNames {

    /** `<32 hex>.<ext>` for [songId]; [ext] is sanitized to a short lowercase token. */
    fun fileName(songId: String, ext: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(songId.toByteArray(Charsets.UTF_8))
        val hex = buildString(32) {
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xFF
                append("0123456789abcdef"[b ushr 4]); append("0123456789abcdef"[b and 0xF])
            }
        }
        return "$hex.${sanitizeExt(ext)}"
    }

    /** The hash part of [fileName] (without extension), for tests and logs. Never log raw ids beside it. */
    fun hashPart(songId: String): String = fileName(songId, "x").substringBefore('.')

    fun sanitizeExt(ext: String): String {
        val clean = ext.lowercase().filter { it.isLetterOrDigit() }.take(5)
        return clean.ifEmpty { "bin" }
    }

    /** The extension [fileName] carries, or "bin" when it has none. */
    fun extensionOf(fileName: String): String = sanitizeExt(fileName.substringAfterLast('.', ""))

    /** What the fetched bytes actually are: container token, extension and mime to store. */
    data class Container(val container: String, val ext: String, val mimeType: String)

    /**
     * Sniffs [header] (the first bytes of a fetched file) for a known audio container.
     * Returns null for anything unrecognized — the fetch is then discarded (§5 step 3).
     */
    fun sniff(header: ByteArray): Container? = when {
        header.size >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte() ->
            Container("webm", "webm", "audio/webm") // EBML: Opus-in-WebM from YouTube
        header.size >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte() ->
            Container("mp4", "m4a", "audio/mp4") // ISO-BMFF: AAC in MP4
        header.size >= 4 && header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte() ->
            Container("ogg", "ogg", "audio/ogg") // Ogg (Opus/Vorbis)
        header.size >= 4 && header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte() -> // "fLaC"
            Container("flac", "flac", "audio/flac")
        header.size >= 3 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte() ->
            Container("mp3", "mp3", "audio/mpeg") // ID3-tagged MP3
        // ADTS AAC first: its sync also matches a bare MP3 frame's, but ADTS carries
        // no MPEG layer bits (the next two bits are AAC's), where an MP3 frame's are set.
        header.size >= 2 && header[0] == 0xFF.toByte() && (header[1].toInt() and 0xF0) == 0xF0 ->
            Container("aac", "aac", "audio/aac")
        header.size >= 2 && header[0] == 0xFF.toByte() && (header[1].toInt() and 0xE0) == 0xE0 &&
            (header[1].toInt() and 0x06) != 0 ->
            Container("mp3", "mp3", "audio/mpeg") // bare MP3 frame sync
        else -> null
    }
}
