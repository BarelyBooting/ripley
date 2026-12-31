package com.barelybooting.rip.transport

import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.session.ServerSession
import org.apache.sshd.server.shell.ShellFactory
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.Environment
import org.apache.sshd.netty.NettyIoServiceFactoryFactory
import org.apache.sshd.common.util.security.SecurityUtils
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.security.KeyPair
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * End-to-end SSH against a real MINA SSHD server on loopback (test-only dependency).
 * Gates: password login and echo work; a repeat connection with the saved key works; a changed
 * host key is refused before any password is sent and without asking the user.
 * Result label: JVM test, not device.
 */
class SshConnectionTest {

    @TempDir
    lateinit var dir: File

    private val servers = mutableListOf<SshServer>()
    private val passwordAttempts = AtomicInteger(0)
    private val conns = mutableListOf<Connection>()

    @AfterEach
    fun stopServers() {
        conns.forEach { it.close() }
        servers.forEach { runCatching { it.stop(true) } }
        servers.clear()
    }

    private fun newKey(): KeyPair {
        val gen = SecurityUtils.getKeyPairGenerator("RSA")
        gen.initialize(2048)
        return gen.generateKeyPair()
    }

    private fun startServer(port: Int, key: KeyPair): SshServer {
        val server = SshServer.setUpDefaultServer()
        server.ioServiceFactoryFactory = NettyIoServiceFactoryFactory()
        server.port = port
        server.keyPairProvider = KeyPairProvider { _ -> listOf(key) }
        server.passwordAuthenticator = PasswordAuthenticator { user, pw, _ ->
            passwordAttempts.incrementAndGet()
            user == "tony" && pw == "secret"
        }
        server.shellFactory = ShellFactory { _ -> EchoCommand() }
        server.start()
        servers += server
        return server
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun passwordLoginAndEchoWork() {
        val port = freePort()
        startServer(port, newKey())
        val gotEcho = CountDownLatch(1)
        val received = ByteArrayOutputStream()
        val listener = recordingListener(received, gotEcho, trustAnswer = true)
        val conn = Connection(true, "127.0.0.1", port, "tony", "secret", File(dir, "known_hosts"), listener)
        conn.start()
        awaitStatus(listener, "Connected")
        conn.send("hello\r".toByteArray())
        assertTrue(gotEcho.await(15, TimeUnit.SECONDS), "no echo; status=${listener.statuses}")
        assertTrue(String(received.toByteArray()).contains("hello"))
        conn.close()
        // 0.9.0 dialog: the real JSch question parses into host, key type and the exact fingerprint of the key
        // that was then saved (known_hosts line: host, type, base64 blob).
        val prompt = com.barelybooting.rip.session.HostKeyPrompt.parse(listener.trustMessages.single())
        val saved = File(dir, "known_hosts").readLines().single { it.isNotBlank() }.trim().split(Regex("\\s+"))
        assertEquals("[127.0.0.1]:$port", prompt?.host, listener.trustMessages.single())
        assertEquals("RSA", prompt?.keyType)
        assertEquals(sshFingerprint(java.util.Base64.getDecoder().decode(saved[2])), prompt?.fingerprint)
    }

    @Test
    fun theBoardsScreenSize_isTheSshTerminals() {
        val port = freePort()
        val size = CopyOnWriteArrayList<String?>()
        val server = startServer(port, newKey())
        server.shellFactory = ShellFactory { _ ->
            object : EchoCommand() {
                override fun start(channel: ChannelSession, env: Environment) {
                    size += env.env[Environment.ENV_COLUMNS]
                    size += env.env[Environment.ENV_LINES]
                    super.start(channel, env)
                }
            }
        }
        for ((cols, rows) in listOf(80 to 25, 132 to 50)) {
            size.clear()
            val gotEcho = CountDownLatch(1)
            val listener = recordingListener(ByteArrayOutputStream(), gotEcho, trustAnswer = true)
            val conn = Connection(true, "127.0.0.1", port, "tony", "secret", File(dir, "known_hosts"), listener, cols = cols, rows = rows)
            conn.start()
            awaitStatus(listener, "Connected")
            conn.send("hello\r".toByteArray())
            assertTrue(gotEcho.await(15, TimeUnit.SECONDS), "no echo; status=${listener.statuses}")
            assertEquals(listOf<String?>("$cols", "$rows"), size.toList())
            conn.close()
        }
    }

    @Test
    fun wrongPasswordIsRejected() {
        val port = freePort()
        startServer(port, newKey())
        val listener = recordingListener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = true)
        val conn = Connection(true, "127.0.0.1", port, "tony", "wrong", File(dir, "known_hosts"), listener)
        conn.start()
        awaitStatus(listener, "Connection ended", timeoutMs = 60_000)
        assertFalse(listener.statuses.any { it.startsWith("Connected") })
        conn.close()
    }

    private fun ask(port: Int, vararg answers: String?): Listener {
        val left = ArrayDeque(answers.toList())
        val l = Listener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = true) { left.removeFirstOrNull() }
        conns += Connection(true, "127.0.0.1", port, "tony", "", File(dir, "known_hosts"), l).also { it.start() }
        return l
    }

    @Test
    fun aServerWithoutSshLogin_isEnteredWithoutAskingForAPassword() {
        val port = freePort()
        startServer(port, newKey()).userAuthFactories = listOf(org.apache.sshd.server.auth.UserAuthNoneFactory.INSTANCE)
        val l = ask(port, "secret")
        awaitStatus(l, "Connected")
        assertEquals(emptyList<String>(), l.asked.toList())
        assertEquals(0, passwordAttempts.get())
    }

    @Test
    fun aServerThatWantsAPassword_isAskedForOnlyThen_andAWrongOneIsAskedAgain() {
        val port = freePort()
        startServer(port, newKey())
        val l = ask(port, "wrong", "secret")
        awaitStatus(l, "Connected")
        assertEquals(listOf("null false", "null true"), l.asked.toList())
        assertEquals(2, passwordAttempts.get())
    }

    @Test
    fun cancel_asksOnce_sendsNothingAndSaysWhy() {
        val port = freePort()
        startServer(port, newKey())
        val l = ask(port, null, "secret")
        awaitStatus(l, "Connection ended")
        assertEquals(1, l.asked.size)
        assertEquals(0, passwordAttempts.get())
        val said = com.barelybooting.rip.session.StatusText.friendly(l.statuses.last())
        assertTrue(said.contains("needs an SSH password"), said)
    }

    @Test
    fun keyboardInteractiveOnly_showsTheServersQuestion() {
        val port = freePort()
        val server = startServer(port, newKey())
        server.userAuthFactories = listOf(org.apache.sshd.server.auth.keyboard.UserAuthKeyboardInteractiveFactory.INSTANCE)
        val l = ask(port, "secret")
        awaitStatus(l, "Connected")
        assertEquals(1, l.asked.size, "${l.asked}")
        assertTrue(l.asked.single().startsWith("Password"), "${l.asked}")
    }

    /**
     * A key that changed must not be accepted, must not prompt the user, and must not receive a
     * password. The first connection learns the key; the second uses a new key on the same port.
     */
    @Test
    fun changedHostKeyFailsClosedWithoutPrompt() {
        val port = freePort()
        val keyA = newKey()
        val first = startServer(port, keyA)
        val firstListener = recordingListener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = true)
        val c1 = Connection(true, "127.0.0.1", port, "tony", "secret", File(dir, "known_hosts"), firstListener)
        c1.start()
        awaitStatus(firstListener, "Connected")
        c1.close()
        assertEquals(1, firstListener.trustCalls.get(), "first use should prompt once")
        // #23: the same server, same port, now presenting a different host key. Stopping it and binding the port
        // again failed with BindException on CI (the closed connection's port is briefly unavailable).
        val keyB = newKey()
        first.keyPairProvider = KeyPairProvider { _ -> listOf(keyB) }

        val attemptsBefore = passwordAttempts.get()
        val secondListener = recordingListener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = true)
        val c2 = Connection(true, "127.0.0.1", port, "tony", "secret", File(dir, "known_hosts"), secondListener)
        c2.start()
        awaitStatus(secondListener, "Connection ended")
        c2.close()

        assertTrue(secondListener.statuses.any { it.contains("host key changed", ignoreCase = true) },
            "status=${secondListener.statuses}")
        assertEquals(0, secondListener.trustCalls.get(), "user must not be asked about a changed key")
        assertEquals(attemptsBefore, passwordAttempts.get(), "no password may be sent to a changed key")
        assertFalse(secondListener.statuses.any { it.startsWith("Connected") })
    }

    /** Control: the same key on a repeat connection connects with no prompt. */
    @Test
    fun repeatConnectionWithSameKeyConnectsWithoutPrompt() {
        val port = freePort()
        startServer(port, newKey())
        val known = File(dir, "known_hosts")
        val l1 = recordingListener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = true)
        Connection(true, "127.0.0.1", port, "tony", "secret", known, l1).also { it.start() }.also {
            awaitStatus(l1, "Connected")
            it.close()
        }
        val l2 = recordingListener(ByteArrayOutputStream(), CountDownLatch(1), trustAnswer = false)
        val c2 = Connection(true, "127.0.0.1", port, "tony", "secret", known, l2)
        c2.start()
        awaitStatus(l2, "Connected")
        c2.close()
        assertEquals(0, l2.trustCalls.get())
    }

    private class Listener(
        val out: ByteArrayOutputStream,
        val gotData: CountDownLatch,
        val trustAnswer: Boolean,
        val password: () -> String? = { null },
    ) : Connection.Listener {
        val asked = CopyOnWriteArrayList<String>()
        override fun password(question: String?, retry: Boolean): String? {
            asked += "$question $retry"
            return password()
        }
        val statuses = CopyOnWriteArrayList<String>()
        val trustCalls = AtomicInteger(0)
        val trustMessages = CopyOnWriteArrayList<String>()
        override fun status(s: String) {
            statuses += s
        }
        override fun data(b: ByteArray) {
            synchronized(out) { out.write(b) }
            gotData.countDown()
        }
        override fun trust(message: String): Boolean {
            trustCalls.incrementAndGet()
            trustMessages += message
            return trustAnswer
        }
    }

    private fun recordingListener(out: ByteArrayOutputStream, gotData: CountDownLatch, trustAnswer: Boolean) =
        Listener(out, gotData, trustAnswer)

    private fun awaitStatus(l: Listener, prefix: String, timeoutMs: Long = 15_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (l.statuses.any { it.startsWith(prefix) }) return
            Thread.sleep(50)
        }
        throw AssertionError("no status starting '$prefix'; got ${l.statuses}")
    }

    /** Echoes everything it reads, so a round trip proves the shell channel works. */
    private open class EchoCommand : Command {
        private var input: InputStream? = null
        private var output: OutputStream? = null
        private var exit: ExitCallback? = null
        private var thread: Thread? = null

        override fun setInputStream(`in`: InputStream) { input = `in` }
        override fun setOutputStream(out: OutputStream) { output = out }
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) { exit = callback }

        override fun start(channel: ChannelSession, env: Environment) {
            thread = Thread {
                val i = input!!
                val o = output!!
                val buf = ByteArray(256)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    o.flush()
                }
                exit?.onExit(0)
            }.also { it.isDaemon = true; it.start() }
        }

        override fun destroy(channel: ChannelSession) {
            thread?.interrupt()
        }
    }

    // ---- Ed25519 host keys (RI-D). JDK 15+ generates these on the JVM; Android below API 33 cannot, see Connection.kt.

    private fun ed25519Key(): KeyPair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    // Not here: an Ed25519-only MINA 2.20.1 server in this test classpath closes the connection for every client
    // configuration (JDK and BouncyCastle signature classes alike, measured 2026-12-12), so it cannot show the app's
    // behaviour. The on-device check uses the lab's Ed25519-only server instead (RI-D report).

    /** The per-session setting that makes Ed25519 work on Android: JSch's BouncyCastle-backed class, instantiable. */
    @Test
    fun ed25519SignatureIsTheBundledProviderClass() {
        val s = com.jcraft.jsch.JSch().getSession("u", "127.0.0.1", 22)
        applyHostKeyAlgorithms(s)
        assertEquals(ED25519_SIGNATURE_CLASS, s.getConfig("ssh-ed25519"))
        val sig = Class.forName(s.getConfig("ssh-ed25519")).getDeclaredConstructor().newInstance() as com.jcraft.jsch.Signature
        sig.init()
    }
}
