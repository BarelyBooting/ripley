package com.barelybooting.rip.device.lab

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.device.imeShown
import com.barelybooting.rip.device.log
import com.barelybooting.rip.device.openAddBbs
import com.barelybooting.rip.device.pressConnect
import com.barelybooting.rip.device.typeInto
import com.barelybooting.rip.device.waitForImeHidden
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Lab test helpers. Phases and lab arguments for a qualification run: tools/qual/lab-phases.txt.
 *
 * Instrumentation arguments (adb shell am instrument -e labHost 10.0.2.2 ...):
 *   labHost (10.0.2.2), labTelnetPort (2323), labSshPort (2222), labSshPort2 (2223), labControlPort (2300),
 *   labUser (lab), labPassword (lab-throwaway-NOT-A-REAL-PASSWORD).
 */
internal object LabArgs {
    private val a get() = InstrumentationRegistry.getArguments()
    private fun s(k: String, d: String) = a.getString(k) ?: d
    val host get() = s("labHost", "10.0.2.2")
    val telnetPort get() = s("labTelnetPort", "2323").toInt()
    val sshPort get() = s("labSshPort", "2222").toInt()
    val sshPort2 get() = s("labSshPort2", "2223").toInt()
    val controlPort get() = s("labControlPort", "2300").toInt()
    val user get() = s("labUser", "lab")
    val password get() = s("labPassword", "lab-throwaway-NOT-A-REAL-PASSWORD")
}

/** Client for the lab's control port (plain TCP line protocol, see tools/lab/README.md). */
internal class LabControl(private val host: String, private val port: Int) {
    private fun call(cmd: String): List<String> {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 5_000)
            s.soTimeout = 10_000
            s.getOutputStream().apply { write((cmd + "\n").toByteArray()); flush() }
            val r = s.getInputStream().bufferedReader()
            val out = mutableListOf<String>()
            while (true) {
                val line = r.readLine() ?: break
                if (line == ".END") break
                out += line
            }
            return out
        }
    }

    fun ping(): Boolean = try { call("PING") == listOf("PONG") } catch (e: Exception) { log("lab control unreachable: $e"); false }
    fun next(): Int = call("NEXT").single().toInt()
    fun log(from: Int): List<JSONObject> = call("LOG $from").filter { it.isNotBlank() }.map { JSONObject(it) }
    fun events(from: Int, ev: String): List<JSONObject> = log(from).filter { it.getString("ev") == ev }

    /** Polls the lab log until [pred] matches an [ev] record at or after [from]. */
    fun await(ev: String, from: Int, timeoutMs: Long = 30_000, pred: (JSONObject) -> Boolean = { true }): JSONObject {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            events(from, ev).firstOrNull(pred)?.let { return it }
            Thread.sleep(250)
        }
        throw AssertionError("lab log never showed '$ev' within ${timeoutMs}ms; records since $from: " + log(from).map { it.getString("ev") })
    }

    /** What the lab was started with: the `scenario` and `presented_key` fields of its lab_start record (may be absent). */
    fun startInfo(): JSONObject? = log(0).firstOrNull { it.getString("ev") == "lab_start" }
}

/**
 * The lab is a required prerequisite of qualification (0.9.0, dispatch section 11). In a qualification run the runner
 * passes `-e labRequired 1`, and a missing lab or the wrong scenario FAILS the test with a message starting
 * [PREREQ_MISSING], which tools/qual/summarize.py reports as COULD NOT RUN (never PASS). Without that argument (an
 * ad-hoc run) the test is skipped instead; the summarizer still counts a skipped required test as COULD NOT RUN.
 */
const val PREREQ_MISSING = "PREREQUISITE MISSING (could not run)"

private fun labRequired(): Boolean = InstrumentationRegistry.getArguments().getString("labRequired") == "1"

/** Stops the test when a prerequisite is missing: a failure in a qualification run, a skip otherwise. */
internal fun requirePrereq(ok: Boolean, what: String) {
    if (ok) return
    if (labRequired()) throw AssertionError("$PREREQ_MISSING: $what")
    assumeTrue("$what: could-not-run", false)
}

internal fun requireLab(): LabControl {
    val c = LabControl(LabArgs.host, LabArgs.controlPort)
    requirePrereq(c.ping(), "lab control port ${LabArgs.host}:${LabArgs.controlPort} unreachable")
    return c
}

/** The lab must have been started with a scenario whose name starts with [prefix] (tools/qual/lab-phases.txt). */
internal fun requireScenario(c: LabControl, prefix: String) {
    val sc = c.startInfo()?.optString("scenario", "") ?: ""
    requirePrereq(sc.startsWith(prefix), "lab scenario is '$sc', test needs '$prefix*'")
}

internal fun hideIme() {
    if (imeShown()) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitForImeHidden()
    }
}

/** Telnet connect through the real form and the cleartext confirmation dialog. */
internal fun ComposeTestRule.connectTelnet(host: String = LabArgs.host, port: Int = LabArgs.telnetPort) {
    openAddBbs()
    onNodeWithText("Telnet (unencrypted)").performClick()
    typeInto("BBS host or IP", host)
    typeInto("Port", port.toString())
    hideIme()
    pressConnect()
    // The form's own Connect button and the dialog's share a label; the dialog one is inside the dialog window.
    onNode(hasText("Connect") and hasAnyAncestor(isDialog())).performClick()
    waitForIdle()
}
