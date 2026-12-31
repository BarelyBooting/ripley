package com.barelybooting.rip.device

import androidx.compose.ui.semantics.getOrNull
import android.content.Context
import android.util.Log
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasText
import androidx.test.platform.app.InstrumentationRegistry
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.netty.NettyIoServiceFactoryFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.Environment
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.shell.ShellFactory
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.ui.test.hasAnyDescendant

/** Logcat tag for every device-test line. Pull with: adb logcat -d -s D011:I */
internal const val TAG = "D011"

/** The only credentials the device tests type. The server accepts exactly this pair. */
internal const val USER = "tony"
internal const val PASSWORD = "secret"

internal val appContext: Context
    get() = InstrumentationRegistry.getInstrumentation().targetContext

internal fun knownHostsFile(): File = File(appContext.filesDir, "known_hosts")

internal fun knownHostsText(): String = knownHostsFile().takeIf { it.exists() }?.readText() ?: ""

internal fun resetKnownHosts() {
    knownHostsFile().delete()
}

internal fun log(msg: String) {
    Log.i(TAG, msg)
}

/**
 * Host keys for the test server, persisted under the app's private files dir so that a second
 * instrumentation run (after the app process was killed) can serve the same identity again.
 * Names are fixtures: "A" is the key a device run trusts first, "B" is a deliberately different key.
 */
internal object HostKeys {
    init { SshdTestSetup.ensure() }

    private fun dir(): File = File(appContext.filesDir, "d011-fixtures").apply { mkdirs() }

    fun pair(name: String): KeyPair {
        val f = File(dir(), "host-$name.keys")
        if (f.exists()) {
            val lines = f.readLines()
            val kf = KeyFactory.getInstance("RSA")
            val dec = Base64.getDecoder()
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(dec.decode(lines[0])))
            val pub = kf.generatePublic(X509EncodedKeySpec(dec.decode(lines[1])))
            return KeyPair(pub, priv)
        }
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        val enc = Base64.getEncoder()
        f.writeText(enc.encodeToString(kp.private.encoded) + "\n" + enc.encodeToString(kp.public.encoded) + "\n")
        return kp
    }

    /** SSH SHA256 fingerprint, the same form JSch prints in the trust prompt. */
    fun fingerprint(kp: KeyPair): String = KeyUtils.getFingerPrint(kp.public)
}

/** Remembers the port a seeding run used, so the restart run can reconnect to the same trust entry. */
internal object SeedState {
    private fun file() = File(appContext.filesDir, "d011-fixtures/seed-port.txt")

    fun savePort(port: Int) {
        file().parentFile?.mkdirs()
        file().writeText(port.toString())
    }

    fun port(): Int = file().readText().trim().toInt()
}

private val handedOutPorts = java.util.Collections.synchronizedSet(HashSet<Int>())

/**
 * A port nobody listens on right now, never one this process already handed out. The old one-liner
 * (ServerSocket(0), close, return) could return the same port twice in a row, and it raced the app's own
 * outgoing loopback sockets, which draw from the same ephemeral range. Tests that deliberately rebind the SAME
 * port (changed-host-key tests) keep the port they were given; they do not call this again.
 */
internal fun freePort(): Int {
    repeat(100) {
        val p = ServerSocket(0).use { it.localPort }
        if (handedOutPorts.add(p)) return p
    }
    error("freePort: no unused port after 100 tries")
}

/** True if something accepts a TCP connection on device loopback at [port]. */
private fun listening(port: Int): Boolean = try {
    java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 300); true }
} catch (e: java.io.IOException) { false }

/** The /proc/net lines mentioning [port], for the log when a bind fails (may be empty if the platform hides them). */
private fun procNetFor(port: Int): String = try {
    val hex = "%04X".format(port)
    listOf("/proc/net/tcp6", "/proc/net/tcp").flatMap { f ->
        File(f).readLines().filter { l -> l.split(Regex("\\s+")).getOrNull(2)?.endsWith(":$hex") == true || l.split(Regex("\\s+")).getOrNull(3)?.endsWith(":$hex") == true }
    }.joinToString(" | ").ifEmpty { "(none visible)" }
} catch (e: Exception) { "(unreadable: ${e.javaClass.simpleName})" }

/**
 * Test-side SSH server (MINA SSHD) in the test process, bound to device loopback. The app connects
 * to 127.0.0.1 over real TCP and runs its normal JSch client path. Counters record what the server
 * saw, so a test can prove whether a password reached the server.
 */
internal class DeviceSshServer(val port: Int, val key: KeyPair) {
    val passwordAttempts = AtomicInteger(0)
    val shellOpens = AtomicInteger(0)
    private var server: SshServer? = null

    fun start(): DeviceSshServer {
        SshdTestSetup.ensure()
        ensureUserHome()
        val s = SshServer.setUpDefaultServer()
        s.ioServiceFactoryFactory = NettyIoServiceFactoryFactory()
        s.port = port
        s.keyPairProvider = KeyPairProvider { _ -> listOf(key) }
        s.passwordAuthenticator = PasswordAuthenticator { user, pw, _ ->
            passwordAttempts.incrementAndGet()
            user == USER && pw == PASSWORD
        }
        s.shellFactory = ShellFactory { _ ->
            shellOpens.incrementAndGet()
            EchoCommand()
        }
        // A test that stops one server and starts another on the same port can reach the bind before the old
        // listener is gone (Netty closes its acceptor asynchronously). Retry for up to 5 s and log what the
        // kernel table shows, so a persistent clash is diagnosable. Any other failure is thrown at once.
        var attempt = 0
        while (true) {
            try {
                s.start()
                break
            } catch (e: java.io.IOException) {
                val bind = generateSequence<Throwable>(e) { it.cause }.any { it is java.net.BindException }
                if (!bind || ++attempt > 20) throw e
                log("server bind on port=$port failed (attempt $attempt): ${procNetFor(port)}; retrying")
                Thread.sleep(250)
            }
        }
        server = s
        log("server started port=$port attempts=${attempt + 1} fp=${HostKeys.fingerprint(key)}")
        return this
    }

    fun stop() {
        server?.stop(true)
        server = null
        // Wait until the listener is really gone, so the next server on this port cannot race it.
        var waited = 0
        while (listening(port) && waited < 50) { Thread.sleep(100); waited++ }
        log("server stopped port=$port (listener gone after ${waited * 100} ms)")
    }
}

/**
 * Keeps MINA SSHD on the platform's own JCA providers (Conscrypt for EC, the platform Ed25519 where it exists).
 *
 * Why: the app declares bcprov-jdk18on, so BouncyCastleProvider is now on the test classpath. MINA then decides BC
 * is available and routes EC work to the provider named "BC". On Android that name resolves to the platform's
 * stripped-down BC, not the bcprov jar, and it cannot supply EC AlgorithmParameters. ECCurves.getParameters swallows
 * that failure and returns null, so the ECCurves static initialiser dies with "No EC params for nistp384"
 * (ExceptionInInitializerError) the first time any MINA server class loads. Telling MINA not to use BC fixes the
 * test server only. It does not touch the app, which never registers BC as a global provider.
 * Must run before the first MINA class that reaches SecurityUtils loads; HostKeys and DeviceSshServer both call it.
 */
internal object SshdTestSetup {
    private var locked = false

    /** True once this process has committed to a MINA provider setup; it cannot be changed afterwards. */
    val isLocked: Boolean get() = locked

    @Synchronized
    fun ensure() {
        if (locked) return
        System.setProperty("org.apache.sshd.registerBouncyCastle", "false")
        locked = true
    }

    /**
     * Ed25519 host-key mode, for Ed25519HostKeyDeviceTest only. MINA 2.20 signs Ed25519 only through a registered
     * BouncyCastle (or a JDK 15+ EdDSA, which Android does not report), so this swaps the platform's stripped "BC"
     * for the bundled full bcprov in THIS process and lets MINA use it. It must be the first MINA setup in the
     * process, so that test is run in its own instrumentation invocation (see its header). Test code only; the
     * app under test is not modified and the process is discarded afterwards.
     */
    @Synchronized
    fun ensureFullBouncyCastle() {
        check(!locked) {
            "SshdTestSetup is already locked in platform-BC mode; run Ed25519HostKeyDeviceTest in its own " +
                "instrumentation invocation (am instrument -e class ...Ed25519HostKeyDeviceTest)"
        }
        java.security.Security.removeProvider("BC")
        java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())
        System.setProperty("org.apache.sshd.registerBouncyCastle", "true")
        locked = true
    }
}

/**
 * MINA's static initialisers call PathUtils.getUserHomeFolder(), which needs user.home. Android
 * does not set it, so the first sshd class load fails with ExceptionInInitializerError. Pointing it
 * at the app's private dir only affects the test server's default paths, never the app's trust store.
 */
private fun ensureUserHome() {
    if (System.getProperty("user.home").isNullOrEmpty()) {
        System.setProperty("user.home", appContext.filesDir.absolutePath)
    }
}

/** Echoes input so a round trip shows the shell channel works. */
private class EchoCommand : Command {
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
            // When the client disconnects, sshd interrupts this thread and the read throws
            // InterruptedIOException. That is normal teardown, not a failure, and an uncaught
            // exception here crashes the instrumentation process (persistence run 1, 2026-11-30).
            try {
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    o.flush()
                }
            } catch (_: java.io.IOException) {
                // Teardown: the session is gone.
            }
            exit?.onExit(0)
        }.also { it.isDaemon = true; it.start() }
    }

    override fun destroy(channel: ChannelSession) {
        thread?.interrupt()
    }
}

// ---- UI driving through the real ConnectScreen and RipleyApp dialog ----

/**
 * Fills the connect form and presses Connect. Fields are found by their label text, not by
 * position. The SSH form is the default, so username and password fields are present.
 */
internal fun ComposeTestRule.fillConnectForm(host: String, port: Int, user: String, password: String) {
    openAddBbs()
    // The app saves the profile, so a Telnet test (TouchDeviceTest, the lab tests) leaves Telnet selected for the next
    // test and the SSH username field is then absent. Select SSH explicitly; clicking the selected segment is a no-op.
    onNodeWithText("SSH (encrypted)").performClick()
    waitForIdle()
    typeInto("BBS host or IP", host)
    typeInto("Port", port.toString())
    typeInto("SSH username", user)
    openAdvanced()
    typeInto("SSH password (not saved)", password)
    // The soft keyboard covers the Connect button on the phone-sized screen. Done clears focus and hides it.
    onNode(hasSetTextAction() and hasAnyDescendant(hasText("SSH password (not saved)")), useUnmergedTree = true)
        .performImeAction()
    waitForIdle()
}

/** The SSH password field is in the form's Advanced section (1.0.11). */
internal fun ComposeTestRule.openAdvanced() {
    if (onAllNodesWithText("Graphics compatibility").fetchSemanticsNodes().isNotEmpty()) return
    onNodeWithTag(com.barelybooting.rip.ui.ADVANCED_TAG).performScrollTo().performClick()
    waitForIdle()
}

/** Since UX phase 1 the app opens on the saved-BBS list. Opens the editor unless it is already open, on SSH (1.0.8 starts on Telnet). */
internal fun ComposeTestRule.openAddBbs() {
    if (onAllNodesWithText("BBS host or IP").fetchSemanticsNodes().isNotEmpty()) return
    awaitHome()
    onHomeNode(hasText(com.barelybooting.rip.ui.ADD_BBS_TEXT)).performClick()
    waitForIdle()
    awaitText("BBS host or IP")
    onNodeWithText("SSH (encrypted)").performClick()
    waitForIdle()
}

/**
 * Scrolls the home list until [matcher] is composed and in view, and returns that node. The list is lazy, so
 * performScrollTo alone cannot reach a row that is off screen.
 */
internal fun ComposeTestRule.onHomeNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
    onNodeWithTag(com.barelybooting.rip.ui.HOME_LIST_TAG).performScrollToNode(matcher)
    return onNode(matcher)
}

/** Waits until the home list holds a board named [name], scrolling to it: the list draws only the rows on screen. */
internal fun ComposeTestRule.awaitBoard(name: String) = waitUntil(20_000) {
    runCatching { onHomeNode(androidx.compose.ui.test.hasText(name)); true }.getOrDefault(false)
}

/** The home screen (saved-BBS list) is showing: where Back and Disconnect return to. */
internal fun ComposeTestRule.homeVisible(): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.HOME_TAG)).fetchSemanticsNodes().isNotEmpty()

/** rc7: the "Disconnect?" question is showing (Disconnect or Back during a live session). */
internal fun ComposeTestRule.disconnectAsked(): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG)).fetchSemanticsNodes().isNotEmpty()

/**
 * Waits for the home list. Since rc7 a Back or Disconnect during a live session first asks "Disconnect?"; with
 * [confirmDisconnect] (the default, for tests about something else) that question is answered Disconnect. Tests of
 * the question itself pass false and answer it themselves.
 */
/** 0.9.1 (#22): the terms screen is showing (until the terms are accepted, it replaces the home list). */
internal fun ComposeTestRule.termsShown(): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.TERMS_TAG)).fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.awaitHome(timeoutMs: Long = 20_000, confirmDisconnect: Boolean = true, acceptTerms: Boolean = true) {
    try {
        // 0.9.1 (#22): a fresh install shows the terms first. Tests about something else accept them; TermsDeviceTest
        // passes false and checks the screen itself.
        if (acceptTerms) {
            waitUntil(timeoutMs) { homeVisible() || termsShown() || disconnectAsked() }
            if (termsShown()) {
                log("awaitHome: accepting the terms")
                onNode(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.TERMS_ACCEPT_TAG)).performScrollTo().performClick()
            }
        }
        waitUntil(timeoutMs) { homeVisible() || (confirmDisconnect && disconnectAsked()) }
        if (!homeVisible() && confirmDisconnect && disconnectAsked()) {
            log("awaitHome: answering the rc7 Disconnect question")
            onNode(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG)).performClick()
            waitUntil(timeoutMs) { homeVisible() }
        }
    } catch (e: Throwable) {
        log("awaitHome timed out; visible tree follows")
        dumpAllRoots()
        throw e
    }
}

/** Logs every window's semantics tree. onRoot() throws when a dialog adds a second root. */
internal fun ComposeTestRule.dumpAllRoots() {
    runCatching { onAllNodes(isRoot(), useUnmergedTree = true).printToLog(TAG) }.onFailure { log("tree dump failed: $it") }
}

internal fun ComposeTestRule.typeInto(label: String, text: String) {
    // In the unmerged tree the label Text is a descendant of its editable node (verified by dump, 2026-11-30).
    val field = onNode(hasSetTextAction() and hasAnyDescendant(hasText(label)), useUnmergedTree = true)
    field.performTextClearance()
    field.performTextInput(text)
}

/** True while the soft keyboard is shown, from the input-method service state. */
internal fun imeShown(): Boolean = shellOut("dumpsys input_method").lines().any { it.contains("mInputShown=true") }

/** Waits for the soft keyboard to finish hiding (its animation is not covered by Compose idle). */
internal fun waitForImeHidden(timeoutMs: Long = 5_000): Boolean {
    val end = System.currentTimeMillis() + timeoutMs
    while (imeShown() && System.currentTimeMillis() < end) Thread.sleep(250)
    return !imeShown()
}

internal fun ComposeTestRule.pressConnect() {
    log("IME hidden before Connect press: ${waitForImeHidden()}")
    captureConnectState("before Connect press")
    // The editor (UX phase 1) is taller than the rc3 form: Connect can sit below the fold, where its bounds are
    // clipped to nothing and a click lands nowhere. Scroll it into view first.
    onNodeWithText("Connect").performScrollTo()
    waitForIdle()
    awaitStableBounds("Connect")
    onNodeWithText("Connect").performClick()
    waitForIdle()
    // Evidence for a Connect press that does nothing: the form is still on screen, so the tree shows
    // what the form holds (field values and any validation message). Logged at debug level (D011:V).
    // 0.9.0 fix (LabTelnetDeviceTest.negotiationAndRipDetect, failing since rc6): for Telnet the form correctly
    // stays under the cleartext dialog, and onRoot() threw "found 2 nodes that satisfy (isRoot)" while dumping this
    // evidence, failing the test in its logging. Dump every root instead, and only when no dialog explains it.
    if (onAllNodesWithText("BBS host or IP").fetchSemanticsNodes().isNotEmpty() &&
        onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
    ) {
        log("Connect press left the connect form on screen; tree follows")
        dumpAllRoots()
    }
}

/** Polls until a node with this text exists, or fails after [timeoutMs]. */
internal fun ComposeTestRule.awaitText(text: String, timeoutMs: Long = 20_000, substring: Boolean = false) {
    try {
        waitUntil(timeoutMs) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) {
        log("awaitText('$text') timed out; visible tree follows")
        onRoot(useUnmergedTree = true).printToLog(TAG)
        throw e
    }
}

internal fun ComposeTestRule.textVisible(text: String, substring: Boolean = false): Boolean =
    onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.awaitGone(text: String, timeoutMs: Long) {
    waitUntil(timeoutMs) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }
}

/** Runs a shell command through UiAutomation and returns its stdout. */
internal fun shellOut(cmd: String): String =
    android.os.ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd),
    ).bufferedReader().use { it.readText() }

/**
 * Evidence only: logs whether the soft keyboard is up, which window has focus, and where the Connect
 * button sits and whether it is disabled, so a Connect press that does nothing can be explained.
 */
internal fun ComposeTestRule.captureConnectState(label: String) {
    val ime = shellOut("dumpsys input_method").lines()
        .filter { it.contains("mInputShown") || it.contains("mImeWindowVis") || it.contains("isInputShown") }
        .joinToString(" | ") { it.trim() }
    val win = shellOut("dumpsys window").lines()
        .filter { it.contains("mCurrentFocus") || it.contains("mInputMethodTarget") }
        .joinToString(" | ") { it.trim() }
    val root = onRoot(useUnmergedTree = true).fetchSemanticsNode().size
    // Since UX phase 1 this can be called on the home list, where there is no Connect button: log that instead.
    val connect = onAllNodesWithText("Connect").fetchSemanticsNodes().firstOrNull()
    val disabled = connect?.config?.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
    log("STATE[$label] ime=[$ime] window=[$win] rootPx=${root.width}x${root.height} " +
        "connectBounds=${connect?.boundsInRoot ?: "none (home list)"} connectDisabled=$disabled")
}

// ---- UX review additions (2026-12-06): written, not yet run ----

/**
 * The Keyboard button's state description (the app's own account of the keyboard: "Keyboard hidden", "opening",
 * "shown" or "did not appear"), or null when the terminal screen is not showing.
 */
internal fun ComposeTestRule.keyboardState(): String? =
    onAllNodes(androidx.compose.ui.test.hasTestTag(com.barelybooting.rip.ui.KEYBOARD_BUTTON_TAG))
        .fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)

/**
 * Waits until a node's bounds are the same on two reads 150 ms apart. A touch injected while the layout is still
 * moving (the keyboard hiding, a scroll) lands where the node was, which looks exactly like a press that did nothing.
 */
internal fun ComposeTestRule.awaitStableBounds(text: String, timeoutMs: Long = 5_000) {
    val end = System.currentTimeMillis() + timeoutMs
    var last = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
    while (System.currentTimeMillis() < end) {
        Thread.sleep(150)
        waitForIdle()
        val now = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        if (now == last) return
        last = now
    }
    log("awaitStableBounds('$text') still moving after $timeoutMs ms: $last")
}

/** 1.0: opens the panel behind the grid button (portrait; the landscape rail shows everything). No-op when it is open. */
internal fun ComposeTestRule.openTools() {
    fun shown(tag: String) = onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    waitForIdle()
    if (shown(com.barelybooting.rip.ui.TOOLS_PANEL_TAG) || !shown(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG)) return
    onNodeWithTag(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG).performClick()
    waitUntil(5_000) { shown(com.barelybooting.rip.ui.TOOLS_PANEL_TAG) }
}
