package com.barelybooting.rip.ui

import android.content.ContextWrapper
import com.barelybooting.rip.sshkey.Ed25519Key
import com.barelybooting.rip.sshkey.KeyFileProblem
import com.barelybooting.rip.sshkey.PublicKeyLine
import com.barelybooting.rip.sshkey.SshKeyNotice
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InputStream

/** #11: the words of the SSH key screen, the size cap on a picked file, and the check in front of Share. */
class SshKeyTextTest {
    @Test
    fun everyOutcomeHasItsOwnWords_withoutDashes() {
        val notices = KeyFileProblem.entries.map { SshKeyNotice.Refused(it) } + listOf(
            SshKeyNotice.Created, SshKeyNotice.Imported, SshKeyNotice.Deleted, SshKeyNotice.StoreFailed,
            SshKeyNotice.DeleteFailed, SshKeyNotice.AlreadyStored, SshKeyNotice.Unreadable,
        )
        val texts = notices.map(SshKeyText::notice)
        assertEquals(texts.size, texts.toSet().size)
        assertTrue(texts.none { it.isBlank() || '\u2014' in it }, texts.toString())
    }

    @Test
    fun pickedFile_isReadUpToTheLimit_howeverMuchIsOffered() {
        var served = 0
        val endless = object : InputStream() {
            override fun read(): Int { served++; return 65 }
        }
        assertEquals(100, readCapped(endless, 100).size)
        assertEquals(100, served)
        assertArrayEquals(byteArrayOf(1, 2, 3), readCapped(byteArrayOf(1, 2, 3).inputStream(), 100))
    }

    /** The context here cannot launch anything: a refused text never reaches it, a real line does. */
    @Test
    fun share_refusesEverythingButAPublicKeyLine() {
        val context = ContextWrapper(null)
        val seed = Ed25519Key.newSeed()
        for (text in listOf("", "hunter2-NOT-REAL", "-----BEGIN OPENSSH", seed.joinToString("") { "%02x".format(it) })) {
            assertFalse(sharePublicKey(context, text))
        }
        assertThrows(RuntimeException::class.java) { sharePublicKey(context, PublicKeyLine.of(Ed25519Key.publicBlob(seed))) }
    }
}
