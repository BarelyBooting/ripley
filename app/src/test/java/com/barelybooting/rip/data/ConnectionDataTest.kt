package com.barelybooting.rip.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.PartialFiles
import com.barelybooting.rip.session.PartialKey
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.transport.KnownHostsStore
import com.jcraft.jsch.HostKeyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64

/**
 * #19: deleting a board clears the last-connection record when it is for that board, and "Clear connection data"
 * clears the record and, only when asked, the trusted host keys. Real DataStore files, no device.
 *
 * Each DataStore file is written at most once per test: the stores are seeded by copying bytes that a throwaway
 * store wrote to another file. DataStore's rename over an existing file fails on a Windows JVM host (see
 * ProfileMigrationTest), so a second write would make the test fail there for a reason that is not the app's.
 */
class ConnectionDataTest {

    @TempDir
    lateinit var dir: File

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val board = SavedBbs("b1", "Example", "bbs.example.org", 2222, true, GraphicsMode.RIP_154, sshUser = "tony")
    private val other = SavedBbs("b2", "Other", "other.example.org", 22, true, GraphicsMode.RIP_154, sshUser = "tony")
    private val record = Profile("bbs.example.org", "2222", "tony", true, GraphicsMode.RIP_20)

    private var seeds = 0

    /** A DataStore at [name] whose file already holds what [write] wrote, without writing to that file. */
    private suspend fun seeded(name: String, write: suspend (ProfileStore, BbsProfileStore) -> Unit) =
        File(dir, name).also { target ->
            val seed = File(dir, "seed-${seeds++}.preferences_pb")
            val seedScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val ds = PreferenceDataStoreFactory.create(scope = seedScope, produceFile = { seed })
                write(ProfileStore(ds), BbsProfileStore(ds))
                ds.data.first()
            } finally {
                seedScope.cancel()
            }
            if (seed.exists()) seed.copyTo(target) // A store that was never written has no file.
        }

    private suspend fun recordStore(content: Profile?): ProfileStore {
        val f = seeded("profile.preferences_pb") { p, _ -> if (content != null) p.save(content) }
        return ProfileStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { f }))
    }

    private suspend fun listStore(content: List<SavedBbs>): BbsProfileStore {
        val f = seeded("bbs_profiles.preferences_pb") { _, l -> l.update { content } }
        return BbsProfileStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { f }))
    }

    private fun <T> test(block: suspend () -> T): T = try {
        runBlocking { block() }
    } finally {
        scope.cancel()
    }

    private fun knownHosts(): File {
        val type = "ssh-ed25519"
        val t = type.toByteArray(Charsets.US_ASCII)
        val pub = ByteArray(32) { it.toByte() }
        val blob = ByteBuffer.allocate(4 + t.size + 4 + pub.size).putInt(t.size).put(t).putInt(pub.size).put(pub).array()
        return File(dir, "known_hosts").apply {
            writeText("[bbs.example.org]:2222 $type ${Base64.getEncoder().encodeToString(blob)}\n")
            assertEquals(HostKeyRepository.OK, KnownHostsStore.check(this, "[bbs.example.org]:2222", blob))
        }
    }

    // Deleting a board.

    @Test
    fun deletingTheBoardTheRecordIsFor_removesTheBoardAndTheRecord() = test {
        val list = listStore(listOf(board, other))
        val last = recordStore(record)
        assertNotNull(last.profile.first(), "seeded record")
        ConnectionData.deleteBoard(list, last, board.id)
        assertEquals(listOf(other), list.profiles.first())
        assertNull(last.profile.first(), "the deleted board's host and username are still on the phone")
    }

    @Test
    fun deletingAnotherBoard_keepsTheRecord() = test {
        val list = listStore(listOf(board, other))
        val last = recordStore(record)
        ConnectionData.deleteBoard(list, last, other.id)
        assertEquals(listOf(board), list.profiles.first())
        assertEquals(record, last.profile.first())
    }

    @Test
    fun deletingAnUnknownId_changesNothing() = test {
        val list = listStore(listOf(board))
        val last = recordStore(record)
        ConnectionData.deleteBoard(list, last, "no-such-id")
        assertEquals(listOf(board), list.profiles.first())
        assertEquals(record, last.profile.first())
    }

    @Test
    fun forget_reportsWhetherItRemovedTheRecord() = test {
        val last = recordStore(record)
        assertFalse(last.forget(other), "a record for another board was removed")
        assertTrue(last.forget(board), "the record for this board was not removed")
        assertNull(last.profile.first())
    }

    /** The matching rule, driven both ways. */
    @Test
    fun refersTo_matchesHostPortProtocolAndSshUser() {
        assertTrue(ProfileStore.refersTo(record, board))
        assertTrue(ProfileStore.refersTo(record.copy(host = "BBS.Example.ORG"), board), "host case")
        assertTrue(ProfileStore.refersTo(record.copy(graphics = GraphicsMode.ANSI_ONLY), board), "graphics is ignored")
        assertFalse(ProfileStore.refersTo(null, board))
        assertFalse(ProfileStore.refersTo(record.copy(host = "bbs.example.net"), board))
        assertFalse(ProfileStore.refersTo(record.copy(port = "22"), board))
        assertFalse(ProfileStore.refersTo(record.copy(user = "someone"), board))
        assertFalse(ProfileStore.refersTo(record.copy(ssh = false), board))
        // Telnet has no SSH username: a stale user field in a Telnet record does not stop the match.
        val telnet = SavedBbs("t", "", "bbs.example.org", 23, false, GraphicsMode.RIP_154)
        assertTrue(ProfileStore.refersTo(Profile("bbs.example.org", "23", "stale", false, GraphicsMode.RIP_154), telnet))
        assertFalse(ProfileStore.refersTo(Profile("bbs.example.org", "23", "", true, GraphicsMode.RIP_154), telnet))
    }

    // Clear connection data (About).

    @Test
    fun clear_removesTheRecord_andKeepsHostKeysAndTheListUnlessAsked() = test {
        val list = listStore(listOf(board))
        val last = recordStore(record)
        val known = knownHosts()
        val keysBefore = known.readText()
        ConnectionData.clear(last, known, hostKeys = false)
        assertNull(last.profile.first(), "last-connection record not cleared")
        assertEquals(keysBefore, known.readText(), "host keys removed without being asked")
        assertEquals(listOf(board), list.profiles.first(), "the saved list changed")
    }

    /** Parts of broken downloads say what somebody fetched, so they go without a box to tick. */
    @Test
    fun clear_removesKeptPartsOfDownloads() = test {
        val parts = PartialFiles(File(dir, PartialFiles.DIR))
        val key = PartialKey("a.zip".toByteArray(), 100, "0")
        parts.forBoard("bbs.example.org").start(key)!!.let { it.write(ByteArray(40), 40); assertTrue(it.keep()) }
        ConnectionData.clear(recordStore(null), knownHosts(), hostKeys = false)
        assertEquals(40L, parts.forBoard("bbs.example.org").find(key))
        ConnectionData.clear(ProfileStore(PreferenceDataStoreFactory.create(scope = scope) { File(dir, "none.preferences_pb") }), knownHosts(), false, parts)
        assertNull(parts.forBoard("bbs.example.org").find(key))
        assertEquals(0, File(dir, PartialFiles.DIR).list()!!.size)
    }

    @Test
    fun clear_withHostKeys_removesEveryTrustedKey_soTheNextConnectionAsksAgain() = test {
        val last = recordStore(record)
        val known = knownHosts()
        File(dir, "known_hosts.tmp").writeText("left over from an interrupted write\n")
        ConnectionData.clear(last, known, hostKeys = true)
        assertNull(last.profile.first())
        assertFalse(known.exists(), "known_hosts still exists")
        assertFalse(File(dir, "known_hosts.tmp").exists(), "temp file still exists")
        assertEquals(HostKeyRepository.NOT_INCLUDED, KnownHostsStore.check(known, "[bbs.example.org]:2222", ByteArray(8)))
    }

    @Test
    fun clear_onAFreshInstall_isFine() = test {
        val last = recordStore(null)
        ConnectionData.clear(last, File(dir, "known_hosts"), hostKeys = true)
        assertNull(last.profile.first())
        assertFalse(File(dir, "known_hosts").exists())
    }
}
