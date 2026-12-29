package com.barelybooting.rip.session

import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.SavedBbsCodec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The four places a masked value could leak (2026-12-13): composer history, session recording or scrollback
 * capture, diagnostics or log export, profile export. Each test below names its path. Where a path does not exist in
 * the app (recording, diagnostics export), the test is a source tripwire that fails when one is added
 * without this rule, and it has a planted-failure twin so the tripwire is known to fire. Scrollback exists since
 * 0.9.2: it is fed by the received screen alone, and may be named only in the files listed here.
 */
class MaskedInputTest {
    private val secret = "hunter2-NOT-REAL"

    // ---- Path 1: composer history ----

    @Test
    fun history_neverRecordsMaskedText_orAnythingSentAtAPasswordPrompt() {
        val h = ComposerHistory()
        assertFalse(h.record(secret, masked = true, atPasswordPrompt = false))
        assertFalse(h.record(secret, masked = false, atPasswordPrompt = true))
        assertTrue(h.record("hello", masked = false, atPasswordPrompt = false))
        assertEquals(listOf("hello"), h.entries)
        assertFalse(h.entries.any { secret in it })
    }

    @Test
    fun history_recordsOrdinaryLines_dedupes_andIsBounded() {
        val h = ComposerHistory(max = 3)
        listOf("a", "b", "a", "c", "d").forEach { h.record(it, masked = false, atPasswordPrompt = false) }
        assertEquals(listOf("a", "c", "d"), h.entries)
        assertFalse(h.record("   ", masked = false, atPasswordPrompt = false))
        h.clear()
        assertTrue(h.entries.isEmpty())
    }

    @Test
    fun passwordPrompt_isDetectedOnTheCursorLine_orTheLastLine() {
        val rows = MutableList(25) { "" }
        rows[3] = "Welcome to the board"
        rows[4] = "Enter your password: "
        assertTrue(PasswordPrompt.detect(rows, 4))
        assertTrue(PasswordPrompt.detect(rows, -1))
        rows[5] = "Main menu (Q)uit"
        assertFalse(PasswordPrompt.detect(rows, 5))
        assertFalse(PasswordPrompt.detect(List(25) { "" }, 0))
        assertTrue(PasswordPrompt.detect(listOf("PW: "), 0))
    }

    @Test
    fun passwordPrompt_rowsSplitsTheGrid() {
        val chars = CharArray(80 * 25) { ' ' }
        "Password:".forEachIndexed { i, c -> chars[80 * 2 + i] = c }
        val rows = PasswordPrompt.rows(chars)
        assertEquals(25, rows.size)
        assertTrue(PasswordPrompt.detect(rows, 2))
    }

    @Test
    fun maskedSend_isTheTextAndOptionalCr_only() {
        assertEquals("$secret\r", MaskedSend.payload(secret, enter = true))
        assertEquals(secret, MaskedSend.payload(secret, enter = false))
    }

    // ---- Path 4: profile export ----

    @Test
    fun profileExport_theStoredListNeverHoldsTheSecret() {
        // Everything a profile can hold, filled, then encoded as stored (the only export of profiles that exists).
        val b = SavedBbs("id", "Board", "bbs.example.org", 22, true, GraphicsMode.RIP_154, "tony", "Tony", true, 1L)
        val stored = SavedBbsCodec.encode(listOf(b))
        assertFalse(secret in stored)
        // The connect request built from a profile carries no password either; the password is a separate argument.
        assertFalse(Profile::class.java.declaredFields.any { "pass" in it.name.lowercase() })
    }

    // ---- Paths 2 and 3: recording/scrollback capture and diagnostics/log export (source tripwires) ----

    private fun mainSources(): List<Pair<String, String>> {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null && !File(d, "app/src/main/AndroidManifest.xml").exists()) d = d.parentFile
        val src = File(d ?: throw AssertionError("repo root not found"), "app/src/main/java")
        return src.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .map { it.name to it.readText().lines().joinToString("\n") { l -> l.substringBefore("//") } }.toList()
    }

    /** Capturing the session (recording, scrollback, transcript) or exporting diagnostics would need one of these. */
    private val captureTokens = listOf(
        "MediaRecorder", "MediaProjection", "PixelCopy", "Scrollback", "scrollback", "Transcript", "transcript",
        "SessionRecord", "sessionRecord", "SessionLog", "SessionTap",
    )
    private val logTokens = listOf(
        "android.util.Log", "Log.d(", "Log.i(", "Log.v(", "Log.w(", "Log.e(", "Log.wtf(", "println(", "System.out",
        "System.err", "printStackTrace", "Timber", "logcat", "FileProvider", "ACTION_SEND",
    )

    /** Scrollback: the files that may name it. Only the grid (Ansi.kt) puts lines in, from what the BBS sent. */
    private val scrollbackFiles = setOf("Scrollback.kt", "Ansi.kt", "SessionViewModel.kt", "ScrollbackView.kt", "TerminalScreen.kt")

    /** 1.0, the session file: the files that may name it. What it is given is pinned in [sessionFileHits]. */
    private val sessionFileFiles = setOf(
        "SessionLog.kt", "SessionViewModel.kt", "SecretGate.kt", "SessionLogControls.kt", "SettingsText.kt", "TerminalScreen.kt",
    )

    /**
     * The session file gets the board's bytes from two places in SessionViewModel, and every way to send something
     * tells the gate first, so an echo cannot come before the gate knows.
     */
    private fun sessionFileHits(sources: List<Pair<String, String>>): List<String> = sources.flatMap { (name, code) ->
        val hits = ArrayList<String>()
        if (name != "SessionLog.kt" && Regex("""\.(fromBoard|textFromBoard)\(""").containsMatchIn(code)) hits += "session file written in $name"
        if (name == "SessionViewModel.kt") {
            fun count(s: String) = Regex(Regex.escape(s)).findAll(code).count()
            if (count("s.board(") != 1 || count("s.text(") != 1 || count(".board(") != 1 || count(".text(") != 1) hits += "session file inputs in $name"
            for (f in listOf("send", "sendRaw", "sendMasked", "tap")) {
                val body = code.substringAfter("\n    fun $f(", "").substringBefore("\n    }")
                val told = body.indexOf("stream.gate.userSends(masked = ${f == "sendMasked"})")
                val sent = Regex("""conn\?\.send\(|sendBytes\(""").find(body)?.range?.first ?: -1
                if (told < 0 || sent < told) hits += "$f does not tell the gate in $name"
            }
            if (count("if (s.log != null) order.catchUp()") != 2) hits += "text waits while saving in $name"
            if (count("conn?.send(") != 3) hits += "another way to send in $name"
        }
        if (name == "TerminalScreen.kt" &&
            ("vm.sendMasked(MaskedSend.payload(text, enter))\n            }," !in code || "ReportMaskedEntry(vm, maskedOpen)" !in code)
        ) {
            hits += "hidden entry not reported in $name"
        }
        hits
    }

    private fun captureHits(sources: List<Pair<String, String>>) =
        hits(sources, captureTokens).filterNot { h ->
            h.substringAfter(" in ") in scrollbackFiles && h.substringBefore(" in ").equals("scrollback", ignoreCase = true) ||
                h.substringAfter(" in ") in sessionFileFiles && h.substringBefore(" in ") in setOf("SessionLog", "SessionTap")
        } + sources.filter { (n, c) -> n != "Ansi.kt" && n != "Scrollback.kt" && (".addRow(" in c || ".addScreen(" in c) }
            .map { "scrollback written in ${it.first}" }

    private fun hits(sources: List<Pair<String, String>>, tokens: List<String>) =
        sources.flatMap { (name, code) -> tokens.filter { it in allowed(name, code) }.map { "$it in $name" } }

    /**
     * 0.9.1 (#22): the report screen opens an email draft (ACTION_SENDTO) to the project address in ReportLaunch.kt.
     * That one call is allowed there; any other ACTION_SEND, in that file or elsewhere, still fires the tripwire.
     * #11: SshKeyShare.kt has the same kind of allowance for its one share of the SSH public key line, which it checks
     * first (ClosedSurfaceTest pins the check).
     */
    private fun allowed(name: String, code: String): String = when (name) {
        "ReportLaunch.kt" -> code.replace("Intent(Intent.ACTION_SENDTO, ReportDraft.MAILTO.toUri())", "")
        "SshKeyShare.kt" -> code.replaceFirst(PUBLIC_KEY_SHARE, "")
        else -> code
    }

    private val PUBLIC_KEY_SHARE = "Intent(Intent.ACTION_SEND).setType(\"text/plain\").putExtra(Intent.EXTRA_TEXT, line)"

    @Test
    fun theSessionFile_isFedOnlyByTheBoard_throughTheGate() {
        val src = mainSources().toMap()
        assertEquals(emptyList<String>(), sessionFileHits(src.toList()))
        fun broken(file: String, from: String, to: String): List<String> {
            val code = src.getValue(file)
            assertTrue(from in code, from)
            return sessionFileHits(listOf(file to code.replaceFirst(from, to)))
        }
        // Planted: each piece of the rule taken away, and a second way in.
        val vm = "SessionViewModel.kt"
        assertEquals(listOf("sendMasked does not tell the gate in $vm"), broken(vm, "userSends(masked = true)", "userSends(masked = false)"))
        assertEquals(listOf("send does not tell the gate in $vm"), broken(vm, "stream.gate.userSends(masked = false)", ""))
        assertEquals(listOf("session file inputs in $vm"), broken(vm, "fun disconnect() {", "fun disconnect() {\n        s.board(1)"))
        assertEquals(listOf("another way to send in $vm"), broken(vm, "fun disconnect() {", "fun disconnect() {\n        conn?.send(b)"))
        val waits = "order.rip(b)\n                        if (s.log != null) order.catchUp()"
        assertEquals(listOf("text waits while saving in $vm"), broken(vm, waits, "order.rip(b)"))
        val screen = "TerminalScreen.kt"
        assertEquals(listOf("session file written in $screen"), broken(screen, "    var input by", "    log.textFromBoard(typed)\n    var input by"))
        assertEquals(listOf("hidden entry not reported in $screen"), broken(screen, "ReportMaskedEntry(vm, maskedOpen)", ""))
        assertEquals(listOf("SessionLog in Connection.kt"), captureHits(listOf("Connection.kt" to "val l = SessionLog(a)")))
        assertEquals(listOf("SessionRecord in SessionLog.kt"), captureHits(listOf("SessionLog.kt" to "class SessionRecorder")))
    }

    @Test
    fun recordingDoesNotExist_andScrollbackIsFedOnlyByTheScreen() {
        val src = mainSources()
        assertTrue(src.size >= 20, "population too small: ${src.size}")
        assertEquals(emptyList<String>(), captureHits(src))
        // Planted: another file naming it, and a listed file writing to it.
        assertEquals(listOf("Scrollback in Connection.kt"), captureHits(listOf("Connection.kt" to "val s = Scrollback()")))
        assertEquals(
            listOf("scrollback written in SessionViewModel.kt"),
            captureHits(listOf("SessionViewModel.kt" to "a.scrollback.addRow(typed)")),
        )
    }

    @Test
    fun scrollback_holdsOnlyWhatTheBoardPrinted_notAHiddenEntryItDidNotEcho() {
        val sent = StringBuilder()
        val a = com.barelybooting.rip.protocol.Ansi { sent.append(it) }
        fun board(s: String) = s.forEach { a.accept(it.code) }
        board("Password: ")
        sent.append(MaskedSend.payload(secret, enter = true))
        board("********\r\n" + "Welcome\r\n".repeat(60) + "\u001b[2J")
        val h = a.history()
        val text = (0 until h.lines).joinToString("\n", transform = h::text)
        assertTrue("Password: ********" in text && "Welcome" in text)
        assertFalse(secret in text)
    }

    @Test
    fun diagnosticsAndLogExport_doNotExist() {
        val src = mainSources()
        assertTrue(src.size >= 20, "population too small: ${src.size}")
        assertEquals(emptyList<String>(), hits(src, logTokens))
    }

    @Test
    fun theTripwiresFireOnPlantedCode() {
        val planted = listOf(
            "Planted.kt" to "fun f(s: String) { android.util.Log.d(\"x\", s) }",
            "Planted2.kt" to "class SessionRecorder { val scrollback = mutableListOf<String>() }",
        )
        assertEquals(listOf("android.util.Log in Planted.kt", "Log.d( in Planted.kt"), hits(planted.take(1), logTokens))
        assertEquals(listOf("scrollback in Planted2.kt", "SessionRecord in Planted2.kt"), hits(planted.drop(1), captureTokens))
        // The report email allowance is one call in one file.
        val email = "Intent(Intent.ACTION_SENDTO, ReportDraft.MAILTO.toUri())"
        assertEquals(emptyList<String>(), hits(listOf("ReportLaunch.kt" to email), logTokens))
        assertEquals(listOf("ACTION_SEND in RipleyApp.kt"), hits(listOf("RipleyApp.kt" to email), logTokens))
        assertEquals(listOf("ACTION_SEND in ReportLaunch.kt"), hits(listOf("ReportLaunch.kt" to "$email\nIntent(Intent.ACTION_SEND)"), logTokens))
        // #11: so is the public key share.
        assertEquals(emptyList<String>(), hits(listOf("SshKeyShare.kt" to PUBLIC_KEY_SHARE), logTokens))
        assertEquals(listOf("ACTION_SEND in RipleyApp.kt"), hits(listOf("RipleyApp.kt" to PUBLIC_KEY_SHARE), logTokens))
        assertEquals(listOf("ACTION_SEND in SshKeyShare.kt"), hits(listOf("SshKeyShare.kt" to "$PUBLIC_KEY_SHARE\n$PUBLIC_KEY_SHARE"), logTokens))
        assertEquals(listOf("ACTION_SEND in SshKeyShare.kt"), hits(listOf("SshKeyShare.kt" to PUBLIC_KEY_SHARE.replace("line", "text")), logTokens))
    }

    /**
     * #11: password managers are invited to the connect form's two SSH fields and nowhere else. The hidden entry
     * and the composer say so to autofill, and the instant-typing view opts out in its own way.
     */
    @Test
    fun autofill_isOnlyOnTheConnectForm() {
        val src = mainSources().toMap()
        val hint = Regex("""contentType\(ContentType\.(\w+)\)""")
        val hinted = src.mapValues { (_, code) -> hint.findAll(code).map { it.groupValues[1] }.toList() }.filterValues { it.isNotEmpty() }
        assertEquals(mapOf("ConnectScreen.kt" to listOf("Username", "Password")), hinted)
        for (name in listOf("MaskedEntry.kt", "TerminalScreen.kt")) {
            assertEquals(1, Regex("contentDataType = ContentDataType\\.None").findAll(src.getValue(name)).count(), name)
            // One text field in each, so the one opt-out covers all of them; a new field needs its own.
            assertEquals(1, Regex("""\bOutlinedTextField\(""").findAll(src.getValue(name)).count(), name)
        }
        assertTrue("IMPORTANT_FOR_AUTOFILL_NO" in src.getValue("ImmediateInput.kt"))
    }

    @Test
    fun maskedEntryAndComposer_keepTheirValueOutOfSavedState() {
        // rememberSaveable would put the value in the saved-instance Bundle (recents, process restore).
        val src = mainSources().toMap()
        val masked = src.getValue("MaskedEntry.kt")
        assertTrue("PasswordVisualTransformation" in masked && "SecureFlagPolicy.SecureOn" in masked && "FLAG_SECURE" in masked)
        assertFalse("rememberSaveable" in masked)
        val terminal = src.getValue("TerminalScreen.kt")
        assertTrue("var input by remember { mutableStateOf(\"\") }" in terminal)
        assertTrue("val history = remember { ComposerHistory() }" in terminal)
    }
}
