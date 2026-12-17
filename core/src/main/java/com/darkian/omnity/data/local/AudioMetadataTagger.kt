package com.darkian.omnity.data.local

import android.content.Context
import android.net.Uri
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.lyrics.LrcParser
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.AndroidArtwork
import org.jaudiotagger.tag.reference.PictureTypes

/** Fields to fill. Existing non-blank tags are never replaced. */
internal data class AudioTagPatch(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val lyrics: Lyrics? = null,
    val artwork: ByteArray? = null,
)

internal data class AudioTagSnapshot(
    val title: String?, val artist: String?, val album: String?, val lyrics: Lyrics?, val hasArtwork: Boolean,
    val durationSeconds: Long, val encoding: String,
)

internal sealed interface TagStageResult {
    data class Ready(val staged: StagedAudioTags) : TagStageResult
    data object NoChange : TagStageResult
    data object UnsupportedFormat : TagStageResult
    data class Failed(val reason: String) : TagStageResult
}

internal data class StagedAudioTags(
    val originalUri: Uri,
    val displayName: String,
    val stagedFile: File,
    val expectedTitle: String?,
    val expectedArtist: String?,
    val expectedAlbum: String?,
    val expectedLyrics: String?,
    val expectedArtwork: Boolean,
    val sourceDurationSeconds: Long,
    val sourceEncoding: String,
    val sourceSize: Long,
    val checksum: String,
)

internal sealed interface TagCommitResult {
    data class PermissionRequired(val action: android.content.IntentSender? = null) : TagCommitResult
    data object Verified : TagCommitResult
    data class Failed(val reason: String) : TagCommitResult
    data class RollbackFailed(val reason: String, val backupFile: File) : TagCommitResult
}

/**
 * Edits a private staging copy only. The caller replaces a shared document after its write
 * authorization is available and keeps a rollback copy until the written document validates.
 */
internal object AudioMetadataTagger {
    private val extensions = setOf("mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "m4p", "mp4", "wav", "wma", "aif", "aifc", "aiff", "dsf")

    fun supported(displayName: String): Boolean = displayName.substringAfterLast('.', "").lowercase() in extensions

    /** Restore any document whose replacement was interrupted by process death. */
    fun recover(context: Context) {
        val dir = File(context.filesDir, "audio-tag-rollback")
        dir.listFiles { file -> file.name.endsWith(".txn") }?.forEach { journal ->
            val (uri, backupName, checksum) = DataInputStream(journal.inputStream()).use { input ->
                Triple(Uri.parse(input.readUTF()), input.readUTF(), input.readUTF())
            }
            val backup = File(dir, backupName)
            require(backup.parentFile == dir && backup.isFile && sha256(backup) == checksum) { "rollback copy is missing or invalid" }
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("document is not writable")
            output.use { stream -> backup.inputStream().use { it.copyTo(stream) }; stream.flush() }
            val verification = File(context.cacheDir, "audio-tag-stage/recovery-${UUID.randomUUID()}.bin")
            verification.parentFile?.mkdirs()
            try {
                val input = context.contentResolver.openInputStream(uri) ?: error("restored document cannot be read")
                input.use { source -> verification.outputStream().use { source.copyTo(it) } }
                require(sha256(verification) == checksum) { "restored document checksum did not match" }
            } finally { verification.delete() }
            journal.delete()
            backup.delete()
        }
    }

    /** Reads existing tags before identification; the original file is only copied to a private temp file. */
    fun inspect(context: Context, uri: Uri, displayName: String, durationMs: Long): AudioTagSnapshot? {
        val extension = displayName.substringAfterLast('.', "").lowercase()
        if (extension !in extensions) return null
        val file = File(File(context.cacheDir, "audio-tag-inspect").apply { mkdirs() }, "${UUID.randomUUID()}.$extension")
        return try {
            val source = context.contentResolver.openInputStream(uri) ?: return null
            source.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            val audio = AudioFileIO.read(file)
            val tag = audio.getTag()
            val text = runCatching { tag?.getFirst(FieldKey.LYRICS)?.trim()?.takeIf(String::isNotEmpty) }.getOrNull()
            val timed = text?.let { LrcParser.parse(it, durationMs) }.orEmpty()
            AudioTagSnapshot(
                title = runCatching { tag?.getFirst(FieldKey.TITLE)?.trim()?.takeIf(String::isNotEmpty) }.getOrNull(),
                artist = runCatching { tag?.getFirst(FieldKey.ARTIST)?.trim()?.takeIf(String::isNotEmpty) }.getOrNull(),
                album = runCatching { tag?.getFirst(FieldKey.ALBUM)?.trim()?.takeIf(String::isNotEmpty) }.getOrNull(),
                lyrics = when { timed.isNotEmpty() -> Lyrics.Synced(timed, "Embedded"); text != null -> Lyrics.Plain(text, "Embedded"); else -> null },
                hasArtwork = runCatching { tag?.artworkList?.isNotEmpty() == true }.getOrDefault(false),
                durationSeconds = audio.audioHeader.trackLength.toLong(),
                encoding = audio.audioHeader.encodingType,
            )
        } catch (_: Exception) {
            null
        } finally { file.delete() }
    }

    fun stage(context: Context, uri: Uri, displayName: String, patch: AudioTagPatch): TagStageResult {
        val extension = displayName.substringAfterLast('.', "").lowercase()
        if (extension !in extensions) return TagStageResult.UnsupportedFormat
        val dir = File(context.cacheDir, "audio-tag-stage").apply { mkdirs() }
        val staged = File(dir, "${UUID.randomUUID()}.$extension")
        try {
            val source = context.contentResolver.openInputStream(uri)
                ?: run { staged.delete(); return TagStageResult.Failed("source could not be opened") }
            source.use { input -> staged.outputStream().use { output -> input.copyTo(output) } }
            val before = AudioFileIO.read(staged)
            val originalTag = before.getTag()
            val tag = before.getTagOrCreateAndSetDefault()
            var changed = false
            changed = fill(tag, FieldKey.TITLE, patch.title) || changed
            changed = fill(tag, FieldKey.ARTIST, patch.artist) || changed
            changed = fill(tag, FieldKey.ALBUM, patch.album) || changed
            patch.lyrics?.let { lyrics -> changed = fill(tag, FieldKey.LYRICS, renderLyrics(lyrics)) || changed }
            val artworkAdded = fillArtwork(tag, patch.artwork)
            changed = artworkAdded || changed
            if (!changed) {
                staged.delete()
                return TagStageResult.NoChange
            }
            before.commit()

            val readBack = AudioFileIO.read(staged)
            val checked = readBack.getTag() ?: return fail(staged, "tag was not readable after write")
            val wantedTitle = expected(originalTag, FieldKey.TITLE, patch.title)
            val wantedArtist = expected(originalTag, FieldKey.ARTIST, patch.artist)
            val wantedAlbum = expected(originalTag, FieldKey.ALBUM, patch.album)
            val wantedLyrics = expected(originalTag, FieldKey.LYRICS, patch.lyrics?.let(::renderLyrics))
            val wantedArtwork = artworkAdded || runCatching { originalTag?.artworkList?.isNotEmpty() == true }.getOrDefault(false)
            if (!matches(checked, FieldKey.TITLE, wantedTitle) ||
                !matches(checked, FieldKey.ARTIST, wantedArtist) ||
                !matches(checked, FieldKey.ALBUM, wantedAlbum) ||
                !matches(checked, FieldKey.LYRICS, wantedLyrics) ||
                wantedArtwork != checked.artworkList?.isNotEmpty()
            ) return fail(staged, "staged tags failed validation")

            val originalHeader = before.getAudioHeader()
            val changedHeader = readBack.getAudioHeader()
            if (originalHeader.trackLength != changedHeader.trackLength ||
                originalHeader.encodingType != changedHeader.encodingType
            ) return fail(staged, "audio stream properties changed during tag write")
            return TagStageResult.Ready(StagedAudioTags(
                originalUri = uri,
                displayName = displayName,
                stagedFile = staged,
                expectedTitle = wantedTitle,
                expectedArtist = wantedArtist,
                expectedAlbum = wantedAlbum,
                expectedLyrics = wantedLyrics,
                expectedArtwork = wantedArtwork,
                sourceDurationSeconds = originalHeader.trackLength.toLong(),
                sourceEncoding = originalHeader.encodingType,
                sourceSize = staged.length(),
                checksum = sha256(staged),
            ))
        } catch (error: Exception) {
            staged.delete()
            return TagStageResult.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    fun validate(file: File, staged: StagedAudioTags): Boolean = runCatching {
        val audio = AudioFileIO.read(file)
        val tag = audio.getTag() ?: return false
        val header = audio.getAudioHeader()
        val hasArtwork = runCatching { tag.artworkList?.isNotEmpty() == true }.getOrDefault(false)
        header.trackLength.toLong() == staged.sourceDurationSeconds && header.encodingType == staged.sourceEncoding &&
            matches(tag, FieldKey.TITLE, staged.expectedTitle) &&
            matches(tag, FieldKey.ARTIST, staged.expectedArtist) &&
            matches(tag, FieldKey.ALBUM, staged.expectedAlbum) &&
            matches(tag, FieldKey.LYRICS, staged.expectedLyrics) &&
            (!staged.expectedArtwork || hasArtwork)
    }.getOrDefault(false)

    /**
     * Replaces the document only after the caller obtained its write grant. A private rollback
     * copy is retained until the resulting document has been parsed and validated.
     */
    fun commit(context: Context, staged: StagedAudioTags, authorized: Boolean): TagCommitResult {
        if (!authorized) return TagCommitResult.PermissionRequired()
        if (!staged.stagedFile.exists() || sha256(staged.stagedFile) != staged.checksum) {
            staged.stagedFile.delete()
            return TagCommitResult.Failed("staged audio changed after validation")
        }
        val backupDir = File(context.filesDir, "audio-tag-rollback").apply { mkdirs() }
        val transactionId = UUID.randomUUID().toString()
        val backup = File(backupDir, "$transactionId.${staged.displayName.substringAfterLast('.', "bin")}")
        val journal = File(backupDir, "$transactionId.txn")
        val check = File(context.cacheDir, "audio-tag-stage/${UUID.randomUUID()}.${staged.displayName.substringAfterLast('.', "mp3")}")
        var journaled = false
        try {
            val resolver = context.contentResolver
            val source = resolver.openInputStream(staged.originalUri)
                ?: return TagCommitResult.Failed("original could not be backed up")
            source.use { input ->
                val backupStream = java.io.FileOutputStream(backup)
                backupStream.use { output -> input.copyTo(output); output.fd.sync() }
            }
            val journalStream = java.io.FileOutputStream(journal)
            DataOutputStream(journalStream).use { output ->
                output.writeUTF(staged.originalUri.toString())
                output.writeUTF(backup.name)
                output.writeUTF(sha256(backup))
                journalStream.fd.sync()
            }
            journaled = true

            val output = try {
                resolver.openOutputStream(staged.originalUri, "wt")
            } catch (error: SecurityException) {
                backup.delete()
                journal.delete()
                val sender = if (android.os.Build.VERSION.SDK_INT == 29 && error is android.app.RecoverableSecurityException) {
                    error.userAction.actionIntent.intentSender
                } else null
                return TagCommitResult.PermissionRequired(sender)
            } ?: run {
                backup.delete()
                journal.delete()
                return TagCommitResult.Failed("storage provider refused the write")
            }
            output.use { stream -> staged.stagedFile.inputStream().use { it.copyTo(stream) }; stream.flush() }

            val written = resolver.openInputStream(staged.originalUri)
                ?: return restore(resolver, staged.originalUri, backup, check, journal, "written document could not be read back")
            written.use { input -> check.outputStream().use { output -> input.copyTo(output) } }
            if (!validate(check, staged)) return restore(resolver, staged.originalUri, backup, check, journal, "written document failed validation")
            journal.delete()
            backup.delete()
            staged.stagedFile.delete()
            check.delete()
            return TagCommitResult.Verified
        } catch (error: SecurityException) {
            // No bytes are written until authorization is granted by Android. If the provider
            // revoked it mid-write, restore while retaining the backup if restoration is denied.
            if (journaled && backup.exists() && backup.length() > 0) return restore(
                context.contentResolver, staged.originalUri, backup, check, journal,
                error.message ?: "write access was revoked",
            )
            backup.delete()
            journal.delete()
            val sender = if (android.os.Build.VERSION.SDK_INT == 29 && error is android.app.RecoverableSecurityException) {
                error.userAction.actionIntent.intentSender
            } else null
            return TagCommitResult.PermissionRequired(sender)
        } catch (error: Exception) {
            if (journaled && backup.exists() && backup.length() > 0) return restore(
                context.contentResolver, staged.originalUri, backup, check, journal,
                error.message ?: error.javaClass.simpleName,
            )
            backup.delete()
            journal.delete()
            return TagCommitResult.Failed(error.message ?: error.javaClass.simpleName)
        } finally {
            check.delete()
        }
    }

    private fun restore(resolver: android.content.ContentResolver, uri: Uri, backup: File, check: File, journal: File, reason: String): TagCommitResult {
        return try {
            val output = resolver.openOutputStream(uri, "wt")
                ?: return TagCommitResult.RollbackFailed(reason, backup)
            output.use { stream -> backup.inputStream().use { it.copyTo(stream) }; stream.flush() }
            val restored = resolver.openInputStream(uri)
                ?: return TagCommitResult.RollbackFailed(reason, backup)
            restored.use { input -> check.outputStream().use { output -> input.copyTo(output) } }
            if (sha256(check) != sha256(backup)) return TagCommitResult.RollbackFailed(reason, backup)
            journal.delete()
            backup.delete()
            TagCommitResult.Failed(reason)
        } catch (error: Exception) {
            TagCommitResult.RollbackFailed("$reason; rollback failed: ${error.message}", backup)
        } finally {
            check.delete()
        }
    }

    private fun fill(tag: Tag, key: FieldKey, value: String?): Boolean {
        val incoming = value?.trim()?.takeIf(String::isNotEmpty) ?: return false
        val current = runCatching { tag.getFirst(key) }.getOrNull()?.trim().orEmpty()
        if (current.isNotEmpty()) return false
        tag.setField(key, incoming)
        return true
    }

    private fun fillArtwork(tag: Tag, value: ByteArray?): Boolean {
        if (value == null || value.isEmpty()) return false
        if (runCatching { tag.artworkList?.isNotEmpty() == true }.getOrDefault(false)) return false
        val mime = when {
            value.size >= 8 && value.take(8).toByteArray().contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) -> "image/png"
            value.size >= 3 && value[0] == 0xff.toByte() && value[1] == 0xd8.toByte() && value[2] == 0xff.toByte() -> "image/jpeg"
            else -> return false
        }
        val artwork = AndroidArtwork().apply {
            binaryData = value
            mimeType = mime
            description = ""
            pictureType = PictureTypes.DEFAULT_ID
        }
        if (!artwork.setImageFromData()) return false
        tag.setField(FieldKey.COVER_ART, artwork)
        return true
    }

    private fun expected(original: Tag?, key: FieldKey, incoming: String?): String? {
        val existing = runCatching { original?.getFirst(key) }.getOrNull()?.trim()?.takeIf(String::isNotEmpty)
        return existing ?: incoming?.trim()?.takeIf(String::isNotEmpty)
    }

    private fun matches(tag: Tag, key: FieldKey, expected: String?): Boolean =
        expected == null || runCatching { tag.getFirst(key).trim() == expected }.getOrDefault(false)

    private fun renderLyrics(lyrics: Lyrics): String = when (lyrics) {
        is Lyrics.Plain -> lyrics.text
        is Lyrics.Synced -> lyrics.lines.joinToString("\n") { line ->
            val stamp = "[${timestamp(line.startMs)}]"
            if (line.wordSynced && line.words.isNotEmpty()) stamp + line.words.joinToString("") { word ->
                "<${timestamp(word.startMs)}>" + word.text
            } else stamp + line.text
        }
    }

    private fun timestamp(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 10
        return "%02d:%02d.%02d".format(total / 6_000, (total / 100) % 60, total % 100)
    }

    private fun fail(file: File, reason: String): TagStageResult.Failed {
        file.delete()
        return TagStageResult.Failed(reason)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
