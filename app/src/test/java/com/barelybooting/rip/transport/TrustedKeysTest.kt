package com.barelybooting.rip.transport

import com.jcraft.jsch.HostKeyRepository
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64

/** #16: the list of trusted host keys, and removing exactly one of them. No device needed. */
class TrustedKeysTest {

    @TempDir
    lateinit var dir: File

    private val type = "ssh-ed25519"

    private fun blob(seed: Int): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val pub = ByteArray(32) { (seed * 31 + it).toByte() }
        return ByteBuffer.allocate(4 + t.size + 4 + pub.size).putInt(t.size).put(t).putInt(pub.size).put(pub).array()
    }

    private fun b64(seed: Int) = Base64.getEncoder().encodeToString(blob(seed))

    private fun file() = File(dir, "known_hosts")

    private fun seed(content: String) = file().writeBytes(content.toByteArray(Charsets.UTF_8))

    private fun loaded(): TrustedKeyList.Loaded = TrustedKeys.read(file()) as TrustedKeyList.Loaded

    @Test
    fun missingFile_isAnEmptyList() {
        val l = loaded()
        assertEquals(emptyList<TrustedKey>(), l.keys)
        assertEquals(0, l.unreadableLines)
        assertFalse(file().exists(), "reading created the file")
    }

    @Test
    fun unreadableFile_isNotAnEmptyList() {
        assertTrue(file().mkdir())
        assertEquals(TrustedKeyList.Unreadable, TrustedKeys.read(file()))
    }

    @Test
    fun fileWithNothingReadable_isNotAnEmptyList() {
        seed("this is not a known_hosts file\n")
        assertEquals(TrustedKeyList.Unreadable, TrustedKeys.read(file()))
    }

    @Test
    fun listsHostPortTypeAndFingerprint() {
        seed("[bbs.example]:2222 $type ${b64(1)}\nplain.example $type ${b64(2)}\n[::1]:23 $type ${b64(3)}\n")
        val keys = loaded().keys
        assertEquals(listOf("bbs.example", "plain.example", "::1"), keys.map { it.addresses.single().host })
        assertEquals(listOf(2222, 22, 23), keys.map { it.addresses.single().port })
        assertEquals(List(3) { type }, keys.map { it.type })
        assertEquals((1..3).map { sshFingerprint(blob(it)) }, keys.map { it.fingerprint })
    }

    @Test
    fun hashedAndMultiHostLines_areListed() {
        val hashed = "|1|F1E1KeoE/eEWhi10WpGv4OdiO6Y=|3988QV0VE8wmZL7suNrYQLITLCg="
        seed("a.example,[b.example]:2022 $type ${b64(1)}\n$hashed $type ${b64(2)}\n")
        val keys = loaded().keys
        assertEquals(listOf("a.example" to 22, "b.example" to 2022), keys[0].addresses.map { it.host to it.port })
        assertFalse(keys[0].hashed)
        assertTrue(keys[1].hashed)
        assertEquals(emptyList<HostAddress>(), keys[1].addresses)
        assertEquals(sshFingerprint(blob(2)), keys[1].fingerprint)
    }

    @Test
    fun commentsBadAndSpecialLines_areCountedNotListed() {
        seed("# note\n\nshort line\n@revoked * $type ${b64(9)}\nh $type ${b64(1)}\n")
        val l = loaded()
        assertEquals(1, l.keys.size)
        assertEquals(1, l.unreadableLines)
        assertEquals(1, l.specialLines)
    }

    @Test
    fun remove_takesOnlyTheChosenKey_andLeavesEveryOtherByte() {
        // CRLF, a comment, odd spacing, a trailing comment field, a bad line, a revoked line for the same key,
        // a second key for the same host and no newline at the end.
        val before = "# caf\u00e9\r\nshort line\n@revoked h $type ${b64(1)}\r\nh   $type\t${b64(1)} me@x\r\n" +
            "h ssh-rsa ${b64(5)}\ng $type ${b64(1)}\r\n\nlast $type ${b64(2)}"
        seed(before)
        val chosen = loaded().keys.first { it.addresses.single().host == "h" && it.type == type }
        assertTrue(KnownHostsStore.removeEntry(file(), chosen))
        val expected = before.replace("h   $type\t${b64(1)} me@x\r\n", "")
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8), file().readBytes())
        assertFalse(File(dir, "known_hosts.tmp").exists())
    }

    @Test
    fun remove_ofAHashedOrMultiHostEntry_removesThatLineOnly() {
        val hashed = "|1|F1E1KeoE/eEWhi10WpGv4OdiO6Y=|3988QV0VE8wmZL7suNrYQLITLCg= $type ${b64(2)}\n"
        val multi = "a,b $type ${b64(1)}\n"
        val single = "a $type ${b64(1)}\n"
        seed(hashed + multi + single)
        assertTrue(KnownHostsStore.removeEntry(file(), loaded().keys[0]))
        assertEquals(multi + single, file().readText())
        assertTrue(KnownHostsStore.removeEntry(file(), loaded().keys[0]))
        assertEquals(single, file().readText())
    }

    @Test
    fun remove_makesTheHostUnknownAgain_andNeverTrustsAnything() {
        seed("[h]:2222 $type ${b64(1)}\n[k]:2222 $type ${b64(2)}\n")
        assertTrue(KnownHostsStore.removeEntry(file(), loaded().keys[0]))
        assertEquals(HostKeyRepository.NOT_INCLUDED, KnownHostsStore.check(file(), "[h]:2222", blob(1)))
        assertEquals(HostKeyRepository.OK, KnownHostsStore.check(file(), "[k]:2222", blob(2)))
    }

    @Test
    fun remove_ofAKeyThatIsNotThere_changesNothing() {
        seed("h $type ${b64(1)}\n")
        val gone = loaded().keys.single()
        seed("h $type ${b64(2)}")
        assertFalse(KnownHostsStore.removeEntry(file(), gone))
        assertEquals("h $type ${b64(2)}", file().readText())
        file().delete()
        assertFalse(KnownHostsStore.removeEntry(file(), gone))
        assertFalse(file().exists(), "removing from a missing file created it")
    }

    @Test
    fun theListMatchesWhatTheConnectionReads() {
        seed("[h]:2222 $type ${b64(1)}\nk,l $type ${b64(2)}\n")
        val jsch = KnownHostsStore.allHostKeys(file()).map { it.host to it.key }
        assertEquals(jsch, loaded().keys.map { it.hosts to it.key })
        assertNull(loaded().keys.firstOrNull { it.hashed })
    }
}
