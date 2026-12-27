package com.barelybooting.rip.session

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** What a kept partial download is recognised by. All three have to be what the board says again. */
class PartialKey(val rawName: ByteArray, val size: Long, val stamp: String)

/** Partial downloads kept for one board. */
interface Partials {
    /** Bytes kept of this file, or null. */
    fun find(key: PartialKey): Long?

    /** A new copy, in place of a kept one. Null when there is no room for it; the download goes on without. */
    fun start(key: PartialKey): Partial?

    /** The kept copy, opened to add to it. */
    fun resume(key: PartialKey): Partial?
}

/** One private copy of a download that is still running or was broken off. */
interface Partial {
    val length: Long

    @Throws(IOException::class)
    fun input(): InputStream

    @Throws(IOException::class)
    fun write(buf: ByteArray, len: Int)

    @Throws(IOException::class)
    fun truncate(length: Long)

    /** Keeps it for next time. False when that failed; then it is gone. */
    fun keep(): Boolean
    fun delete()

    /** Nobody decided: a copy the person agreed to keep earlier stays, a new one goes. */
    fun abandon()
}

/**
 * Partial downloads, in the app's own storage (no permission, no backup). A copy is written beside the document the
 * person chose, so a broken download can go on next time although the incomplete document itself is removed.
 *
 * A file's name here is a hash of the board, the file's name, its size and its date: nothing the board sent is part of
 * a path, and the folder does not say which boards or files they were. Copies are kept only after the person said so,
 * at most [maxTotal] bytes together (the oldest go first) and [MAX_AGE_MS]. "Clear connection data" removes them all.
 */
class PartialFiles(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxTotal: Long = FileTransfer.MAX_FILE,
    private val usable: (File) -> Long = File::getUsableSpace,
) {
    /** [host]: the board. The session adds the protocol and port, so two boards on one host never share a copy. */
    fun forBoard(host: String): Partials = object : Partials {
        private fun kept(key: PartialKey) = File(dir, nameOf(host, key) + KEPT)

        override fun find(key: PartialKey): Long? =
            kept(key).takeIf { it.isFile && fresh(it) }?.length()?.takeIf { it in 1..key.size }

        override fun start(key: PartialKey): Partial? {
            kept(key).delete()
            // Room for this copy and the document, which may be on the same storage, and some to spare for the phone.
            if (key.size <= 0 || key.size > maxTotal) return null
            return try {
                dir.mkdirs()
                if (usable(dir) < 2 * key.size + SPARE) return null
                Copy(File.createTempFile("new", RUNNING, dir), kept(key), isKept = false)
            } catch (e: IOException) {
                null
            }
        }

        override fun resume(key: PartialKey): Partial? {
            if (find(key) == null) return null
            return try {
                Copy(kept(key), kept(key), isKept = true)
            } catch (e: IOException) {
                null
            }
        }
    }

    /** Removes copies that are too old and those of a session that ended without a decision. Call with no transfer running. */
    fun tidy() {
        for (f in files()) if (f.name.endsWith(RUNNING) || !fresh(f)) f.delete()
    }

    /** Removes every copy. False when something is still there. */
    fun clear(): Boolean {
        for (f in files()) f.delete()
        return files().isEmpty()
    }

    private fun files(): List<File> = dir.listFiles()?.filter { it.name.endsWith(KEPT) || it.name.endsWith(RUNNING) }.orEmpty()

    /** A date in the future counts as old: the clock was changed and the age is not known. */
    private fun fresh(f: File): Boolean = clock() - f.lastModified() in -DAY_MS..MAX_AGE_MS

    private fun makeRoom(latest: File) {
        var total = 0L
        for (f in listOf(latest) + files().filter { it.name.endsWith(KEPT) && it != latest }.sortedByDescending { it.lastModified() }) {
            total += f.length()
            if (total > maxTotal) f.delete()
        }
    }

    private inner class Copy(private var file: File, private val keptAs: File, private var isKept: Boolean) : Partial {
        private var out: OutputStream? = open()
        override var length = file.length()
            private set

        private fun open(): OutputStream = BufferedOutputStream(FileOutputStream(file, true), 64 * 1024)

        override fun input(): InputStream {
            out?.flush()
            return file.inputStream().buffered()
        }

        override fun write(buf: ByteArray, len: Int) {
            (out ?: throw IOException("closed")).write(buf, 0, len)
            length += len
        }

        override fun truncate(length: Long) {
            close()
            FileOutputStream(file, true).use { it.channel.truncate(length) }
            this.length = length
            out = open()
        }

        private fun close(): Boolean = try {
            out?.close()
            true
        } catch (e: IOException) {
            false
        } finally {
            out = null
        }

        override fun keep(): Boolean {
            if (!close() || (file != keptAs && !file.renameTo(keptAs))) {
                file.delete()
                return false
            }
            file = keptAs
            isKept = true
            file.setLastModified(clock())
            makeRoom(file)
            return file.isFile
        }

        override fun delete() {
            close()
            file.delete()
        }

        override fun abandon() {
            if (isKept) close() else delete()
        }
    }

    companion object {
        const val DIR = "partial-downloads"
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val MAX_AGE_DAYS = 14
        const val MAX_AGE_MS = MAX_AGE_DAYS * DAY_MS
        private const val SPARE = 64L shl 20
        private const val KEPT = ".part"
        private const val RUNNING = ".tmp"

        /** Lengths go in first, so no two different keys can run together into the same text. */
        internal fun nameOf(host: String, key: PartialKey): String {
            val d = MessageDigest.getInstance("SHA-256")
            val parts = listOf(host.trim().lowercase().toByteArray(), key.rawName, key.size.toString().toByteArray(), key.stamp.toByteArray())
            for (p in parts) {
                d.update("${p.size}:".toByteArray())
                d.update(p)
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
