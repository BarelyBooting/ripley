package com.barelybooting.rip.transport

import com.barelybooting.rip.session.StatusText
import com.barelybooting.rip.sshkey.Ed25519Key
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.util.buffer.ByteArrayBuffer
import org.apache.sshd.netty.NettyIoServiceFactoryFactory
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.shell.ShellFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * #11: SSH key login against a real MINA SSHD server on loopback, and the rule that matters most: no key is offered
 * and nothing is signed unless the host key was accepted first. JVM test, not device.
 */
class SshKeyLoginTest {
    @TempDir
    lateinit var dir: File

    private val seed = Ed25519Key.newSeed()
    private val signatures = AtomicInteger(0)
    private val key = LoginKey(Ed25519Key.publicBlob(seed)) { signatures.incrementAndGet(); Ed25519Key.sign(seed, it) }

    /** Public key blobs the server was offered (queries and logins alike), and passwords it was sent. */
    private val offered = CopyOnWriteArrayList<ByteArray>()
    private val passwords = CopyOnWriteArrayList<String>()
    private var accepted: ByteArray = key.publicBlob
    private val servers = mutableListOf<SshServer>()
    private val conns = mutableListOf<Connection>()

    @AfterEach
    fun stop() {
        conns.forEach { it.close() }
        servers.forEach { runCatching { it.stop(true) } }
    }

    private fun hostKey(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun startServer(host: KeyPair = hostKey(), methods: String? = null): SshServer = SshServer.setUpDefaultServer().apply {
        ioServiceFactoryFactory = NettyIoServiceFactoryFactory()
        port = ServerSocket(0).use { it.localPort }
        keyPairProvider = KeyPairProvider { _ -> listOf(host) }
        publickeyAuthenticator = PublickeyAuthenticator { _, k, _ ->
            val blob = ByteArrayBuffer().apply { putRawPublicKey(k) }.compactData
            offered += blob
            blob.contentEquals(accepted)
        }
        passwordAuthenticator = PasswordAuthenticator { _, pw, _ -> passwords += pw; pw == "secret" }
        methods?.let { org.apache.sshd.core.CoreModuleProperties.AUTH_METHODS.set(this, it) }
        shellFactory = ShellFactory { _ -> IdleShell() }
        start()
        servers += this
    }

    private class Seen(val trust: Boolean, val replace: Boolean = false, val whileAsked: () -> Unit = {}) : Connection.Listener {
        val statuses = CopyOnWriteArrayList<String>()
        override fun status(s: String) { statuses += s }
        override fun data(b: ByteArray) {}
        override fun trust(message: String): Boolean { whileAsked(); return trust }
        override fun hostKeyChanged(host: String, newFingerprint: String, savedFingerprint: String): Boolean { whileAsked(); return replace }
    }

    private fun connect(port: Int, l: Seen, password: String = "", loginKey: (() -> LoginKey?)? = { key }): String {
        conns += Connection(true, "127.0.0.1", port, "caller", password, File(dir, "known_hosts"), l, loginKey).also { it.start() }
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end) {
            l.statuses.firstOrNull()?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("no status")
    }

    private fun nothingLeftThePhone(): Boolean = offered.isEmpty() && signatures.get() == 0 && passwords.isEmpty()

    @Test
    fun keyLogsIn_andOnlyAfterTheHostKeyIsTrusted() {
        var before = false
        val s = connect(startServer().port, Seen(trust = true, whileAsked = { Thread.sleep(300); before = nothingLeftThePhone() }))
        assertTrue(s.startsWith("Connected"), s)
        assertTrue(before, "something was offered while the user was still being asked")
        assertTrue(offered.isNotEmpty())
        offered.forEach { assertArrayEquals(key.publicBlob, it) }
        assertTrue(signatures.get() >= 1)
        assertTrue(passwords.isEmpty())
    }

    @Test
    fun rejectedHostKey_getsNoKeyOfferAndNoPassword() {
        val s = connect(startServer().port, Seen(trust = false), password = "secret")
        assertTrue(s.startsWith("Connection ended"), s)
        Thread.sleep(300)
        assertTrue(nothingLeftThePhone(), "offers=${offered.size} signatures=$signatures passwords=${passwords.size}")
    }

    @Test
    fun changedHostKey_getsNothingWhenRefused_andTheKeyOnlyAfterReplacement() {
        val server = startServer()
        assertTrue(connect(server.port, Seen(trust = true)).startsWith("Connected"))
        conns.forEach { it.close() }
        offered.clear()
        signatures.set(0)
        val changed = hostKey()
        server.keyPairProvider = KeyPairProvider { _ -> listOf(changed) }

        val refused = connect(server.port, Seen(trust = true), password = "secret")
        assertTrue(refused.contains("host key changed"), refused)
        Thread.sleep(300)
        assertTrue(nothingLeftThePhone(), "offers=${offered.size} signatures=$signatures passwords=${passwords.size}")

        var before = false
        val s = connect(server.port, Seen(trust = true, replace = true, whileAsked = { Thread.sleep(300); before = nothingLeftThePhone() }))
        assertTrue(s.startsWith("Connected"), s)
        assertTrue(before)
        assertTrue(offered.isNotEmpty())
    }

    @Test
    fun savedHostKey_connectsWithTheKeyWithoutAsking() {
        val port = startServer().port
        assertTrue(connect(port, Seen(trust = true)).startsWith("Connected"))
        assertTrue(connect(port, Seen(trust = false)).startsWith("Connected"))
    }

    @Test
    fun boardWithoutKeyLogin_offersNoKey() {
        val s = connect(startServer().port, Seen(trust = true), password = "secret", loginKey = null)
        assertTrue(s.startsWith("Connected"), s)
        assertTrue(offered.isEmpty())
        assertEquals(listOf("secret"), passwords.toList())
    }

    @Test
    fun refusedKey_sendsNoEmptyPassword_andTheStatusSaysWhatToDo() {
        accepted = ByteArray(0)
        val s = connect(startServer().port, Seen(trust = true))
        assertTrue(s.contains(LOGIN_KEY_REFUSED), s)
        assertTrue(StatusText.friendly(s).contains("did not accept your SSH key"), StatusText.friendly(s))
        assertTrue(offered.isNotEmpty())
        assertEquals(emptyList<String>(), passwords.toList())
    }

    @Test
    fun refusedKeyWithATypedPassword_fallsBackToThePassword() {
        accepted = ByteArray(0)
        assertTrue(connect(startServer().port, Seen(trust = true), password = "secret").startsWith("Connected"))
        assertEquals(listOf("secret"), passwords.toList())
    }

    @Test
    fun serverThatWantsKeyAndPassword_getsBoth() {
        val s = connect(startServer(methods = "publickey,password").port, Seen(trust = true), password = "secret")
        assertTrue(s.startsWith("Connected"), s)
        assertTrue(offered.isNotEmpty())
        assertEquals(listOf("secret"), passwords.toList())
    }

    @Test
    fun missingKey_endsBeforeAnyConnection() {
        ServerSocket(0).use { listening ->
            listening.soTimeout = 500
            val s = connect(listening.localPort, Seen(trust = true), loginKey = { null })
            assertTrue(s.contains(NO_LOGIN_KEY), s)
            assertTrue(StatusText.friendly(s).contains("no key it can use"))
            assertTrue(runCatching { listening.accept() }.isFailure, "the server was contacted")
        }
    }

    @Test
    fun keyThatCannotBeOpened_endsWithAPlainReason() {
        val broken = LoginKey(key.publicBlob) { throw IllegalStateException("keystore detail") }
        val s = connect(startServer().port, Seen(trust = true), loginKey = { broken })
        assertTrue(s.startsWith("Connection ended"), s)
        assertTrue(s.contains(NO_LOGIN_KEY), s)
        assertFalse(s.contains("keystore detail"), s)
    }

    @Test
    fun telnet_neverAsksForTheKey() {
        val asked = AtomicInteger(0)
        ServerSocket(0).use { server ->
            val l = Seen(trust = true)
            conns += Connection(false, "127.0.0.1", server.localPort, "", "", File(dir, "known_hosts"), l, { asked.incrementAndGet(); key })
                .also { it.start() }
            server.accept().use { peer ->
                peer.soTimeout = 500
                val got = runCatching { peer.getInputStream().read() }
                assertTrue(got.isFailure, "Telnet sent a byte on its own: $got")
            }
        }
        assertEquals(0, asked.get())
        assertEquals(0, signatures.get())
    }

    /** A shell that says nothing and stays open. */
    private class IdleShell : Command {
        override fun setInputStream(`in`: InputStream) {}
        override fun setOutputStream(out: OutputStream) {}
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) {}
        override fun start(channel: ChannelSession, env: Environment) {}
        override fun destroy(channel: ChannelSession) {}
    }
}
