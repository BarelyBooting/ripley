package com.barelybooting.rip.device

import android.app.UiAutomation
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.ui.DISCONNECT_STAY_TAG
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.INPUT_MODE_TAG
import com.barelybooting.rip.ui.MODE_COMPOSE_STATE
import com.barelybooting.rip.ui.MODE_IMMEDIATE_STATE
import com.barelybooting.rip.ui.TerminalInputView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Issue 1: keys from a hardware keyboard sometimes did not reach the terminal. Every key here goes through the real
 * input path (UiAutomation, or the shell's `input` command), and what counts is what the BBS received, byte for byte.
 * The log says how far each key got: injected, seen by the activity window, consumed there, received by the BBS,
 * with the focused view, window focus and keyboard state around it.
 *
 * `-e rounds N` repeats each scenario (default 2). The app runs on its own clock, as it does for a user.
 */
@RunWith(AndroidJUnit4::class)
class HardwareKeyboardDeviceTest {
    // Not a Compose test rule: under one, recomposition, effects and delays run only while the test itself waits for
    // Compose, on the test's own clock. A test that types without waiting then finds a terminal that never took focus.
    @get:Rule
    val scenario = ActivityScenarioRule(MainActivity::class.java)

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val rounds = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 2
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val rx = ByteArrayOutputStream()
    @Volatile private var closed = false
    @Volatile private var stream: ((Int) -> ByteArray)? = null
    @Volatile private var streamGapMs = 5L
    private lateinit var vm: SessionViewModel
    private lateinit var activity: MainActivity
    private val seen = StringBuffer()
    private val failures = mutableListOf<String>()

    @Before
    fun start() {
        scenario.scenario.onActivity { activity = it }
        Thread {
            while (!closed) {
                val c = try { server.accept() } catch (e: Exception) { return@Thread }
                Thread {
                    try {
                        val out = c.getOutputStream()
                        out.write(byteArrayOf(-1, -5, 1, -1, -5, 3)); out.write("Ready\r\n".toByteArray()); out.flush()
                        var k = 0
                        while (!closed && !c.isClosed) {
                            val s = stream
                            if (s != null) { out.write(s(k++)); out.flush() }
                            Thread.sleep(if (s == null) 20 else streamGapMs)
                        }
                    } catch (e: Exception) { /* the app closed the socket */ }
                }.apply { isDaemon = true }.start()
                Thread {
                    val b = ByteArray(1024)
                    while (true) {
                        val n = try { c.getInputStream().read(b) } catch (e: Exception) { -1 }
                        if (n < 0) break
                        synchronized(rx) { rx.write(b, 0, n) }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        vm = RawUi.onMain { ViewModelProvider(activity)[SessionViewModel::class.java] }
        RawUi.onMain { trace(activity) }
    }

    @After
    fun stop() {
        closed = true
        stream = null
        instr.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        RawUi.onMain { vm.disconnect() }
        server.close()
    }

    /** Logs what the activity window is given and what it does with it. The app's own callback still runs. */
    private fun trace(a: MainActivity) {
        val inner = a.window.callback
        a.window.callback = object : Window.Callback by inner {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val focus = a.currentFocus
                val used = inner.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_DOWN) {
                    seen.append(if (event.keyCode == KeyEvent.KEYCODE_ENTER) '\r' else event.unicodeChar.toChar())
                    log("HWKEY window key=${KeyEvent.keyCodeToString(event.keyCode)} consumed=$used focus=${name(focus)} touchMode=${a.window.decorView.isInTouchMode}")
                }
                return used
            }
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                log("HWKEY windowFocus=$hasFocus focus=${name(a.currentFocus)}")
                inner.onWindowFocusChanged(hasFocus)
            }
        }
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(
            ViewTreeObserver.OnGlobalFocusChangeListener { old, new -> log("HWKEY focus ${name(old)} -> ${name(new)}") },
        )
    }

    private fun name(v: View?) = if (v == null) "none" else v.javaClass.simpleName

    private fun state(): String = RawUi.onMain {
        val a = activity
        val ime = a.window.decorView.rootWindowInsets?.let { android.os.Build.VERSION.SDK_INT >= 30 && it.isVisible(android.view.WindowInsets.Type.ime()) }
        "focus=${name(a.currentFocus)} windowFocus=${a.hasWindowFocus()} ime=$ime widthDp=${a.resources.configuration.screenWidthDp} status='${vm.status.value}'"
    }

    private fun received(): String {
        val b = synchronized(rx) { rx.toByteArray() }
        val sb = StringBuilder()
        var i = 0
        while (i < b.size) {
            val v = b[i].toInt() and 255
            if (v == 255) { i += 3; continue }
            if (v != 0) sb.append(v.toChar())
            i++
        }
        return sb.toString()
    }

    private fun connect() {
        RawUi.onMain { vm.disconnect() }
        Thread.sleep(200)
        synchronized(rx) { rx.reset() }
        val p = Profile("127.0.0.1", server.localPort.toString(), "", ssh = false, graphics = GraphicsMode.RIP_154)
        RawUi.onMain { vm.connect(p, "") }
        RawUi.await(15_000, "connected: ${vm.status.value}") { vm.status.value.startsWith("Connected ·") }
    }

    /** Types [text] and records whether the BBS got exactly that, in order. [shell]: through the `input` command. */
    private fun type(label: String, text: String, shell: Boolean, gapMs: Long = 30) {
        val before = received()
        seen.setLength(0)
        val start = state()
        if (shell) {
            shellOut("input keyboard text $text")
            shellOut("input keyboard keyevent 66")
        } else {
            text.forEach { RawUi.key(it); Thread.sleep(gapMs) }
            RawUi.key('\r')
        }
        val want = text + "\r"
        val end = SystemClock.uptimeMillis() + 5_000
        while (received().removePrefix(before) != want && SystemClock.uptimeMillis() < end) Thread.sleep(20)
        val got = received().removePrefix(before)
        val ok = got == want
        val line = "$label ${if (shell) "shell" else "uiautomation"} sent='${want.trim()}' window='${seen.toString().trim()}' bbs='${got.trim()}' before[$start] after[${state()}]"
        log("HWKEY ${if (ok) "OK" else "LOST"} $line")
        if (!ok) failures += line
    }

    /**
     * The cause of issue 1, without the race: the input method must not be offered a plain key at all. Before the fix
     * it was, and Gboard, still starting, kept the first key and returned it after the second one or never.
     */
    @Test
    fun plainKeysAreTakenBeforeTheInputMethod_andOthersAreNot() {
        connect()
        RawUi.await(10_000, "terminal has focus") { RawUi.onMain { activity.currentFocus is TerminalInputView } }
        val before = received()
        fun offered(code: Int, meta: Int = 0): List<Boolean> = RawUi.onMain {
            val v = activity.currentFocus!!
            val t = SystemClock.uptimeMillis()
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { v.dispatchKeyEventPreIme(KeyEvent(t, t, it, code, 0, meta)) }
        }
        assertEquals("z", listOf(true, true), offered(KeyEvent.KEYCODE_Z))
        assertEquals("up arrow", listOf(true, true), offered(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals("Ctrl-C", listOf(true, true), offered(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        assertEquals("Enter", listOf(true, true), offered(KeyEvent.KEYCODE_ENTER))
        // Back still hides the soft keyboard first, and Meta shortcuts, Shift and volume are not terminal keys.
        assertEquals("Back", listOf(false, false), offered(KeyEvent.KEYCODE_BACK))
        assertEquals("Meta-Z", listOf(false, false), offered(KeyEvent.KEYCODE_Z, KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON))
        assertEquals("Shift", listOf(false, false), offered(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals("Volume", listOf(false, false), offered(KeyEvent.KEYCODE_VOLUME_UP))
        val want = "z\u001b[A\u0003\r"
        RawUi.await(5_000, "the keys at the BBS") { received().removePrefix(before).length >= want.length }
        assertEquals("each key once", want, received().removePrefix(before))
    }

    private fun word(i: Int) = "k" + ('a' + i % 26) + "zq" + (10 + i) + "typing"

    private fun verdict(name: String, runs: Int) {
        log("HWKEY-TALLY $name runs=$runs failed=${failures.size}")
        assertEquals("keys lost in ${failures.size} of $runs: ${failures.joinToString("\n")}", 0, failures.size)
    }

    private fun ansi(k: Int): ByteArray =
        "\u001b[${1 + k % 24};1H\u001b[${31 + k % 7}m line $k ${"#".repeat(k % 60)}\u001b[K".toByteArray(Charsets.ISO_8859_1)

    /** A picture and then a text screen by turns, slower than the settle time, so the soft keyboard goes up and down. */
    private fun flip(k: Int): ByteArray = when (k % 160) {
        0 -> "!|*\r\n!|c0E|B00002020|L00005050\r\n".toByteArray(Charsets.ISO_8859_1)
        80 -> "!|*\r\n\u001b[2J\u001b[Htext screen $k\r\n".toByteArray(Charsets.ISO_8859_1)
        else -> "\u001b[5;1H tick $k".toByteArray(Charsets.ISO_8859_1)
    }

    /** The moment the status reads Connected, before the keyboard has been raised, and again while it comes up. */
    @Test
    fun rightAfterConnect() {
        var n = 0
        repeat(rounds) { i ->
            for (wait in longArrayOf(0, 300, 600, 900)) {
                connect()
                Thread.sleep(wait)
                type("connect+${wait}ms", word(n), shell = false); n++
            }
            connect()
            type("connect+0ms", word(i), shell = true); n++
        }
        verdict("rightAfterConnect", n)
    }

    @Test
    fun whileTextStreams() = streaming("whileTextStreams", ::ansi)

    @Test
    fun whileTheScreenFlipsBetweenPictureAndText() = streaming("whileTheScreenFlips", ::flip, 10)

    private fun streaming(name: String, s: (Int) -> ByteArray, gap: Long = 5) {
        connect()
        streamGapMs = gap
        stream = s
        Thread.sleep(500)
        var n = 0
        repeat(rounds * 5) { i ->
            type("$name#$i", word(i), shell = i % 5 == 4); n++
            Thread.sleep(137)
        }
        verdict(name, n)
    }

    @Test
    fun afterADialogCloses() {
        connect()
        stream = ::ansi
        var n = 0
        repeat(rounds * 3) { i ->
            RawUi.tap(RawUi.steadyCentre(RawUi.tag(DISCONNECT_TAG)))
            RawUi.await(5_000, "question shown") { RawUi.centre(RawUi.tag(DISCONNECT_STAY_TAG)) != null }
            if (i % 3 == 2) {
                // Answered from the keyboard, so the window that comes back is in key mode, not touch mode. While the
                // soft keyboard is up, Android spends the first Back on hiding it, so a second one may be needed.
                val asked = { RawUi.centre(RawUi.tag(DISCONNECT_STAY_TAG)) != null }
                repeat(2) { if (asked()) { instr.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); Thread.sleep(700) } }
            } else {
                val at = RawUi.steadyCentre(RawUi.tag(DISCONNECT_STAY_TAG))
                RawUi.tap(at)
                Thread.sleep(300)
                log("HWKEY Stay tapped at $at, now at ${RawUi.centre(RawUi.tag(DISCONNECT_STAY_TAG))}")
            }
            RawUi.await(5_000, "question gone") { RawUi.centre(RawUi.tag(DISCONNECT_STAY_TAG)) == null }
            RawUi.await(5_000, "window focus") { RawUi.onMain { activity.hasWindowFocus() } }
            type("dialog#$i", word(i), shell = i % 3 == 1); n++
        }
        verdict("afterADialogCloses", n)
    }

    @Test
    fun afterRotation() {
        connect()
        stream = ::ansi
        // Android's own "Viewing full screen" window appears the first time the terminal hides the system bars and takes
        // the keys typed meanwhile (seen on API 31). One turn there and back first, so the rounds measure the app.
        instr.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
        Thread.sleep(6_000)
        instr.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        Thread.sleep(2_000)
        RawUi.await(10_000, "window focus") { RawUi.onMain { activity.hasWindowFocus() } }
        var n = 0
        repeat(rounds * 2) { i ->
            val to = if (i % 2 == 0) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0
            val before = RawUi.onMain { activity.resources.configuration.orientation }
            instr.uiAutomation.setRotation(to)
            RawUi.await(10_000, "rotated") { RawUi.onMain { activity.resources.configuration.orientation } != before }
            // Turning swaps the layout and makes a new input view, so for a moment nothing has focus. A key typed in
            // that moment can still be lost or arrive late (measured on API 31, open part of issue 1); how long it lasts
            // is limited and logged here, and from the moment the terminal has focus again every key must arrive.
            val turned = SystemClock.uptimeMillis()
            RawUi.await(3_000, "terminal has focus after the turn") {
                RawUi.onMain { activity.hasWindowFocus() && activity.currentFocus.let { it is TerminalInputView && it.isAttachedToWindow } }
            }
            log("HWKEY terminal has focus ${SystemClock.uptimeMillis() - turned} ms after the turn")
            type("rotation+focus#$i", word(n), shell = false); n++
            Thread.sleep(1_500)
            type("rotation+settled#$i", word(n), shell = i % 4 == 3); n++
        }
        verdict("afterRotation", n)
    }

    @Test
    fun afterReturningFromAnotherApp() {
        connect()
        stream = ::ansi
        var n = 0
        repeat(rounds) { i ->
            shellOut("am start -W -a android.settings.SETTINGS")
            RawUi.await(10_000, "other app in front") { RawUi.onMain { !activity.hasWindowFocus() } }
            Thread.sleep(700)
            shellOut("am start -W --activity-single-top -n com.barelybooting.rip/.MainActivity")
            RawUi.await(10_000, "app in front") { RawUi.onMain { activity.hasWindowFocus() } }
            type("return#$i", word(i), shell = i % 2 == 1); n++
        }
        verdict("afterReturningFromAnotherApp", n)
    }

    /** A keyboard in Compose mode types into the composer, so this checks only the way back to Instant. */
    @Test
    fun afterSwitchingToComposeAndBack() {
        connect()
        stream = ::ansi
        RawUi.tap(RawUi.steadyCentre(RawUi.tag(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG)))
        repeat(rounds) { i ->
            RawUi.tap(RawUi.steadyCentre(RawUi.tag(INPUT_MODE_TAG)))
            RawUi.await(5_000, "Compose") { RawUi.centre(RawUi.tagWithState(INPUT_MODE_TAG, MODE_COMPOSE_STATE)) != null }
            Thread.sleep(400)
            RawUi.tap(RawUi.steadyCentre(RawUi.tag(INPUT_MODE_TAG)))
            RawUi.await(5_000, "Instant") { RawUi.centre(RawUi.tagWithState(INPUT_MODE_TAG, MODE_IMMEDIATE_STATE)) != null }
            type("mode#$i", word(i), shell = i % 2 == 1)
        }
        verdict("afterSwitchingToComposeAndBack", rounds)
    }

    /** Tablet, Chromebook or desktop mode: a session control is clicked with a mouse, then typing goes on. */
    @Test
    fun afterAMouseClickOnAControl() {
        connect()
        type("mouse-before", word(0), shell = false)
        RawUi.tap(RawUi.steadyCentre(RawUi.tag(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG)))
        repeat(rounds) { i ->
            val p = RawUi.steadyCentre { n ->
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Show ANSI text only") == true
            }
            RawUi.tap(p, InputDevice.SOURCE_MOUSE)
            Thread.sleep(500)
            type("mouse#$i", word(i + 1), shell = i % 2 == 1)
        }
        verdict("afterAMouseClickOnAControl", rounds + 1)
    }
}
