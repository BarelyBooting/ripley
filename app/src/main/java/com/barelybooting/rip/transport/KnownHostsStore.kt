package com.barelybooting.rip.transport

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Base64

/**
 * The only code that reads or writes known_hosts. Every operation runs under one lock.
 *
 * Every write replaces the whole file: write a temp file, fsync it, rename it over the target, then fsync
 * the directory. A crash before the rename leaves the old file; after it, the new file. A missing file means
 * "unknown", which needs explicit trust. A file that cannot be parsed throws, and the caller refuses. Nothing
 * here returns "trusted" for a file it could not read.
 */
internal object KnownHostsStore {
    private val lock = Any()

    /** JSch's answer for [host] and [key]: OK, NOT_INCLUDED (unknown) or CHANGED. A missing file is NOT_INCLUDED. */
    fun check(file: File, host: String, key: ByteArray): Int {
        synchronized(lock) {
            if (!file.exists()) return HostKeyRepository.NOT_INCLUDED
            return repo(file).check(host, key)
        }
    }

    /** Raw key blobs saved for [host] and [type]. Empty when there are none or the file is missing. */
    fun savedKeys(file: File, host: String, type: String): List<ByteArray> {
        synchronized(lock) {
            if (!file.exists()) return emptyList()
            return repo(file).getHostKey(host, type).map { Base64.getDecoder().decode(it.key) }
        }
    }

    /** Records a first-use trust decision. Keeps every other line; throws if the file was not written. */
    fun add(file: File, hostkey: HostKey, beforeRename: () -> Unit = {}, afterRename: () -> Unit = {}) {
        synchronized(lock) {
            val line = "${hostkey.host} ${hostkey.type} ${hostkey.key}"
            writeAtomically(file, readLines(file) + line, beforeRename, afterRename)
        }
    }

    /**
     * Replaces the saved key of [type] for [host] with [key]. Other lines are kept. Throws if nothing was
     * persisted; the caller must then refuse. Returning normally means the new key is on disk.
     */
    fun replaceKey(
        file: File,
        host: String,
        type: String,
        key: ByteArray,
        beforeRename: () -> Unit = {},
        afterRename: () -> Unit = {},
    ) {
        synchronized(lock) {
            val kept = readLines(file).filterNot { isEntryFor(it, host, type) }
            val newLine = "$host $type ${Base64.getEncoder().encodeToString(key)}"
            writeAtomically(file, kept + newLine, beforeRename, afterRename)
        }
    }

    /** Removes entries for [host] (and [type] and [keyBase64] when given). Atomic, like every write here. */
    fun remove(file: File, host: String, type: String?, keyBase64: String?) {
        synchronized(lock) {
            val before = readLines(file)
            val kept = before.filterNot { line ->
                val f = line.trim().split(Regex("\\s+"))
                val i = if (f.firstOrNull()?.startsWith("@") == true) 1 else 0
                f.size >= i + 3 && !f[0].startsWith("#") &&
                    f[i].split(',').contains(host) &&
                    (type == null || f[i + 1] == type) &&
                    (keyBase64 == null || f[i + 2] == keyBase64)
            }
            if (kept.size != before.size) writeAtomically(file, kept, {}, {})
        }
    }

    /**
     * Forgets every trusted key (#19, "Clear connection data" in About): deletes the file and any temp file left
     * by an interrupted write. A missing file means "unknown", so every host asks for trust again. Throws if the
     * file is still there afterwards.
     */
    fun clear(file: File) {
        synchronized(lock) {
            File(file.parentFile, file.name + ".tmp").delete()
            file.delete()
            if (file.exists()) throw java.io.IOException("could not delete ${file.name}")
        }
    }

    /** Every saved entry, for JSch's getHostKey(). Empty when the file is missing. */
    fun allHostKeys(file: File): Array<HostKey> {
        synchronized(lock) {
            if (!file.exists()) return emptyArray()
            return repo(file).hostKey
        }
    }

    /**
     * The whole file for the trusted-keys screen, one char per byte, or null when there is no file. Throws when it
     * cannot be read, or when SSH (through [allHostKeys]) cannot parse it.
     */
    fun text(file: File): String? {
        synchronized(lock) {
            if (!file.exists()) return null
            allHostKeys(file)
            return String(file.readBytes(), Charsets.ISO_8859_1)
        }
    }

    /**
     * #16: removes the one chosen entry: every unmarked line with its host field, key type and key. Every other
     * byte of the file is kept, including line ends and @revoked lines for the same key. Never adds anything.
     * Returns false, and writes nothing, when no line matches. Throws if the file was not written.
     */
    fun removeEntry(file: File, entry: TrustedKey): Boolean {
        synchronized(lock) {
            if (!file.exists()) return false
            val lines = String(file.readBytes(), Charsets.ISO_8859_1).split(Regex("(?<=\n)"))
            val kept = lines.filterNot { TrustedKeys.entry(it) == entry }
            if (kept.size == lines.size) return false
            writeBytesAtomically(file, kept.joinToString("").toByteArray(Charsets.ISO_8859_1), {}, {})
            return true
        }
    }

    private fun repo(file: File): HostKeyRepository = JSch().apply { setKnownHosts(file.absolutePath) }.hostKeyRepository

    private fun readLines(file: File): List<String> = if (file.exists()) file.readLines(Charsets.UTF_8) else emptyList()

    /**
     * Writes [lines] to [target] atomically. Failures before the rename remove the temp file and rethrow.
     * [beforeRename] and [afterRename] are fault-injection seams for the JVM tests; production passes no-ops.
     * The directory fsync is best effort: the rename has already happened, and some filesystems cannot open a
     * directory for fsync.
     */
    internal fun writeAtomically(target: File, lines: List<String>, beforeRename: () -> Unit, afterRename: () -> Unit) {
        writeBytesAtomically(target, lines.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8), beforeRename, afterRename)
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray, beforeRename: () -> Unit, afterRename: () -> Unit) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            beforeRename()
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        afterRename()
        runCatching { FileChannel.open(target.parentFile.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
