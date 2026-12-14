package com.barelybooting.rip.transport

import com.jcraft.jsch.HostKeyRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Base64

/**
 * JVM tests for the atomic known_hosts store (D-011 item C). Failure injection uses the beforeRename and afterRename
 * seams. No device needed. Keys are well-formed ssh-ed25519 blobs with a fixed public part, not real host keys.
 */
class KnownHostsStoreTest {

    @TempDir
    lateinit var dir: File

    private val host = "[127.0.0.1]:2222"
    private val type = "ssh-ed25519"
    private val old = blob(1)
    private val new = blob(2)

    private fun blob(seed: Int): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val pub = ByteArray(32) { (seed * 31 + it).toByte() }
        return ByteBuffer.allocate(4 + t.size + 4 + pub.size).putInt(t.size).put(t).putInt(pub.size).put(pub).array()
    }

    private fun line(key: ByteArray) = "$host $type ${Base64.getEncoder().encodeToString(key)}"

    private fun file() = File(dir, "known_hosts")

    private fun seed(content: String) = file().writeText(content)

    private fun check(key: ByteArray): Int = KnownHostsStore.check(file(), host, key)

    /** Anything other than OK means the key was not trusted. A thrown exception counts as not trusted. */
    private fun assertNotTrusted(key: ByteArray, message: String) {
        val r = runCatching { check(key) }.getOrNull()
        assertTrue(r != HostKeyRepository.OK, "$message (check returned $r)")
    }

    // Baseline: the store reads what it wrote.

    @Test
    fun savedKey_isOk_andOtherKeyIsChanged() {
        seed(line(old) + "\n")
        assertEquals(HostKeyRepository.OK, check(old))
        assertEquals(HostKeyRepository.CHANGED, check(new))
    }

    @Test
    fun replaceKey_persistsNewKey_andDropsOldEntry() {
        seed(line(old) + "\n")
        KnownHostsStore.replaceKey(file(), host, type, new)
        assertEquals(HostKeyRepository.OK, check(new))
        assertEquals(HostKeyRepository.CHANGED, check(old), "the old key is still trusted")
        assertEquals(1, file().readLines().count { it.startsWith("$host ") }, "old entry left behind or duplicated")
    }

    // Item C (i): a failure before the rename leaves the old file intact.

    @Test
    fun failureBeforeRename_keepsOldFile_andTrustsNothingNew() {
        seed(line(old) + "\n")
        val before = file().readText()
        assertThrows(IOException::class.java) {
            KnownHostsStore.replaceKey(file(), host, type, new, beforeRename = { throw IOException("injected before rename") })
        }
        assertEquals(before, file().readText(), "a failure before rename changed the committed file")
        assertFalse(File(dir, "known_hosts.tmp").exists(), "temp file left behind after a failed write")
        assertEquals(HostKeyRepository.OK, check(old), "the previous trust record was lost")
        assertNotTrusted(new, "the new key was trusted although its write failed")
    }

    @Test
    fun failureBeforeRename_withNoPriorFile_trustsNothing() {
        assertThrows(IOException::class.java) {
            KnownHostsStore.replaceKey(file(), host, type, new, beforeRename = { throw IOException("injected") })
        }
        assertFalse(file().exists(), "a file appeared from a failed write")
        assertEquals(HostKeyRepository.NOT_INCLUDED, check(new))
    }

    // Item C (ii): a failure after the rename leaves the new file intact.

    @Test
    fun failureAfterRename_keepsNewFile() {
        seed(line(old) + "\n")
        assertThrows(IOException::class.java) {
            KnownHostsStore.replaceKey(file(), host, type, new, afterRename = { throw IOException("injected after rename") })
        }
        val entries = file().readLines().filter { it.startsWith("$host ") }
        assertEquals(listOf(line(new)), entries, "the committed replacement did not survive the failure")
        assertEquals(HostKeyRepository.OK, check(new))
        assertEquals(HostKeyRepository.CHANGED, check(old))
    }

    // Item C (iii): a corrupt or missing trust file never yields an automatic acceptance.

    @Test
    fun missingFile_isUnknown_notTrusted() {
        assertFalse(file().exists())
        assertEquals(HostKeyRepository.NOT_INCLUDED, check(old))
    }

    @Test
    fun corruptFile_neverAcceptsAnyKey() {
        seed("garbage line with no fields\n$host ssh-ed25519 %%%not-base64%%%\n")
        assertNotTrusted(old, "a corrupt file trusted the old key")
        assertNotTrusted(new, "a corrupt file trusted the new key")
    }

    @Test
    fun corruptFile_replacementThatFailsIsNotTrusted() {
        seed("$host ssh-ed25519 %%%not-base64%%%\n")
        assertThrows(IOException::class.java) {
            KnownHostsStore.replaceKey(file(), host, type, new, beforeRename = { throw IOException("injected") })
        }
        assertNotTrusted(new, "a failed replacement over a corrupt file trusted the new key")
    }

    @Test
    fun replacedKey_differsFromOld_soTheOldIsNotAccepted() {
        // Guard against a planted-equal blob: the two fixtures must actually differ.
        assertNotEquals(Base64.getEncoder().encodeToString(old), Base64.getEncoder().encodeToString(new))
    }
}
