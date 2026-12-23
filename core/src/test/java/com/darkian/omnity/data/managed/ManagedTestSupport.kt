package com.darkian.omnity.data.managed

import java.io.File
import java.nio.file.Files

/** Controllable clock for the policy core. */
class FakeClock(@Volatile var nowValue: Long = 1_000_000_000_000L) : ManagedClock {
    override fun nowMs(): Long = nowValue
    fun advance(ms: Long) {
        nowValue += ms
    }
}

/** In-memory [EntryStore] backed by a map; survives "crash" re-instantiation in tests. */
class FakeEntryStore : EntryStore {
    private val rows = LinkedHashMap<String, ManagedEntry>()

    @Synchronized override fun get(songId: String): ManagedEntry? = rows[songId]

    @Synchronized override fun put(entry: ManagedEntry) {
        rows[entry.songId] = entry
    }

    @Synchronized override fun remove(songId: String) {
        rows.remove(songId)
    }

    @Synchronized override fun all(): List<ManagedEntry> = rows.values.toList()
}

/** Real temp files (so lengths and magic are honest), with injectable failures. */
class FakeFileOps : RealFileOps() {
    /** File names (not paths) whose deletion should fail. */
    val failDeleteNames = mutableSetOf<String>()

    @Volatile var failRename = false
    @Volatile var failFsync = false

    override fun delete(file: File): Boolean =
        if (file.name in failDeleteNames) false else super.delete(file)

    override fun rename(from: File, to: File): Boolean =
        if (failRename) false else super.rename(from, to)

    override fun fsyncFile(file: File) {
        if (!failFsync) super.fsyncFile(file)
    }
}

/** A store wired to temp dirs, a fake clock and a fake downloads-completeness check. */
class ManagedFixture(
    val rootDir: File = Files.createTempDirectory("managed").toFile(),
    val clock: FakeClock = FakeClock(),
    val entryStore: FakeEntryStore = FakeEntryStore(),
    val fileOps: FakeFileOps = FakeFileOps(),
    val leases: LeaseRegistry = LeaseRegistry(),
    var downloadsComplete: (String) -> Boolean = { false },
    var configValue: ManagedConfig = ManagedConfig(
        capacityBytes = 10L * 1024 * 1024,
        retentionMs = 7L * 24 * 60 * 60 * 1000,
        enabled = true,
        reserveBytes = 1024L,
    ),
) {
    val paths: ManagedPaths = ManagedPaths(
        rootDir = File(rootDir, "managed_music"),
        tmpDir = File(rootDir, "managed_music/tmp"),
        filesDir = File(rootDir, "managed_music/files"),
    )

    init {
        paths.tmpDir.mkdirs()
        paths.filesDir.mkdirs()
    }

    fun store(): ManagedStore = ManagedStore(
        entries = entryStore,
        fileOps = fileOps,
        clock = clock,
        leases = leases,
        config = { configValue },
        downloadsCompleteVerified = { downloadsComplete(it) },
        paths = paths,
    )

    /** The store the engine under test uses, so its counters are observable. */
    val sharedStore: ManagedStore by lazy { store() }

    /** A WEBM-magic file of exactly [bytes] bytes. */
    fun webmBytes(bytes: Int): ByteArray {
        val data = ByteArray(bytes)
        if (bytes >= 4) {
            data[0] = 0x1A; data[1] = 0x45; data[2] = 0xDF.toByte(); data[3] = 0xA3.toByte()
        }
        return data
    }

    /** Writes [bytes] as a managed file named for [songId] and returns it. */
    fun writeManagedFile(songId: String, bytes: Int = 4096, ext: String = "webm"): File {
        val file = paths.fileNamed(ManagedNames.fileName(songId, ext))
        file.writeBytes(webmBytes(bytes))
        return file
    }
}

/** Polls [condition] in real time until it holds or [timeoutMs] passes (engine tests). */
fun awaitTrue(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (condition()) return true
        Thread.sleep(10L)
    }
    return condition()
}
