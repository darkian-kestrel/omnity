package com.darkian.omnity.data.managed

import java.io.File
import java.io.RandomAccessFile

/** The clock the store reads. Injected so tests control time (never `System.currentTimeMillis` deep in the store). */
fun interface ManagedClock {
    fun nowMs(): Long
}

/** Wall clock for production. */
object SystemManagedClock : ManagedClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}

/**
 * Every file operation the store and the commit protocol perform, behind one
 * interface so tests can inject ENOSPC, rename, fsync and delete failures (§5).
 */
interface FileOps {
    fun exists(file: File): Boolean
    fun length(file: File): Long
    fun lastModified(file: File): Long
    /** Files directly inside [dir] (never recursive), empty when it is not a directory. */
    fun list(dir: File): List<File>
    fun mkdirs(dir: File)
    /** The first [max] bytes of [file], or fewer when it is shorter. */
    fun header(file: File, max: Int): ByteArray
    /** True when [file] is gone afterwards (already missing counts as success). */
    fun delete(file: File): Boolean
    fun rename(from: File, to: File): Boolean
    fun fsyncFile(file: File)
    /** Best-effort directory fsync; reconciliation, not this, is the correctness backstop (§5 step 7). */
    fun fsyncDir(dir: File)
    fun usableSpace(at: File): Long
    fun totalSpace(at: File): Long
}

/** The real filesystem. Directory fsync uses `Os` and never throws. */
class RealFileOps : FileOps {
    override fun exists(file: File): Boolean = file.exists()
    override fun length(file: File): Long = file.length()
    override fun lastModified(file: File): Long = file.lastModified()
    override fun list(dir: File): List<File> = dir.listFiles()?.toList().orEmpty()
    override fun mkdirs(dir: File) {
        dir.mkdirs()
    }
    override fun header(file: File, max: Int): ByteArray = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(max)
            var read = 0
            while (read < max) {
                val n = input.read(buf, read, max - read)
                if (n < 0) break
                read += n
            }
            buf.copyOf(read)
        }
    }.getOrDefault(ByteArray(0))
    override fun delete(file: File): Boolean = !file.exists() || file.delete()
    override fun rename(from: File, to: File): Boolean = from.renameTo(to)
    override fun fsyncFile(file: File) {
        runCatching { RandomAccessFile(file, "rw").use { it.fd.sync() } }
    }
    override fun fsyncDir(dir: File) {
        runCatching {
            val fd = android.system.Os.open(dir.absolutePath, android.system.OsdAndroidConstants.O_RDONLY, 0)
            try {
                android.system.Os.fsync(fd)
            } finally {
                android.system.Os.close(fd)
            }
        }
    }
    override fun usableSpace(at: File): Long = at.usableSpace
    override fun totalSpace(at: File): Long = at.totalSpace
}
