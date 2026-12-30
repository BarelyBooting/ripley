package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.RipMux
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** The session file: what goes in, what must never go in, and what happens when the storage fails. */
class SessionLogTest {
    private val secret = "hunter2-NOT-REAL"

    private class Memory(val failAfter: Int = Int.MAX_VALUE, val refuse: Boolean = false, val hold: CountDownLatch? = null) : TransferSink {
        val out = ByteArrayOutputStream()
        @Volatile var committed = false
        @Volatile var discarded = false
        override val free: Long? = null
        override fun open() { if (refuse) throw IOException("revoked") }
        override fun write(buf: ByteArray, len: Int) {
            hold?.await()
            if (out.size() + len > failAfter) throw IOException("ENOSPC")
            out.write(buf, 0, len)
        }
        override fun commit() { committed = true }
        override fun discard(): Boolean { discarded = true; return true }
        val text get() = String(out.toByteArray(), Charsets.UTF_8)
    }

    /** One session as SessionViewModel wires it: bytes in, screen, gate, file. */
    private inner class Session(val form: LogForm, val sink: Memory = Memory(), charset: Charset = Charset.CP437, max: Long = SessionLog.MAX_BYTES, queued: Int = SessionLog.QUEUED, start: Boolean = true, val screen: Ansi = Ansi { }) {
        var now = 1_000L
        val tap = SessionTap { now }
        val mux = RipMux("RIPSCRIP015410", { tap.text(it, screen) }, { }, { })
        @Volatile var state: LogState? = null
        val log = SessionLog(sink, form, charset, tap.gate, { state = it }, max, queued)

        init { if (start) save() }

        fun save() { tap.log = log; log.start() }

        fun board(s: String) = board(s.toByteArray(Charsets.ISO_8859_1))
        fun board(b: ByteArray) {
            for (z in b) { val v = z.toInt() and 255; tap.board(v); mux.accept(v) }
            mux.flush()
            tap.settle(screen)
        }
        fun types(masked: Boolean = false) = tap.gate.userSends(masked)

        fun end(): String {
            log.stop()
            await { state is LogState.Ended }
            return sink.text
        }
    }

    private fun await(done: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!done()) { check(System.nanoTime() < end) { "timed out" }; Thread.sleep(5) }
    }

    /** The password question is found by the screen's own width: with 80 assumed, row 30 of 132 columns is elsewhere. */
    @Test
    fun everyScreenSize_leavesThePasswordOut() {
        for (size in TermSize.entries) for (charset in Charset.entries) for (form in LogForm.entries) {
            val s = Session(form, charset = charset, screen = Ansi(size.cols, size.rows, charset == Charset.UTF_8) { })
            s.board("hello\r\n\u001b[${size.rows};1HMain menu\u001b[${size.rows - 3};${size.cols - 40}HPassword: ")
            s.types()
            s.board(secret)
            val text = s.end()
            assertTrue("hello" in text, "$size $charset $form")
            assertFalse(secret in text, "$size $charset $form")
        }
    }

    // ---- content ----

    @Test
    fun ansiForm_isTheBoardsBytesUnchanged() {
        val bytes = ByteArray(5000) { (it * 7).toByte() }.filter { it != '|'.code.toByte() }.toByteArray() + "!|c0F|R0A0AHA90|\r\nHi".toByteArray()
        val s = Session(LogForm.ANSI)
        s.board(bytes)
        s.end()
        assertArrayEquals(bytes, s.sink.out.toByteArray())
        assertTrue(s.sink.committed)
        assertEquals(LogState.Ended(bytes.size.toLong(), null), s.state)
    }

    @Test
    fun textForm_isReadable() {
        val s = Session(LogForm.TEXT)
        s.board("\u001b[2J\u001b[1;33mWelcome\u001b[0m\r\nCaf\u0082 \u00c9\u00cd\u00bb\r\n\r\n")
        s.board("\u001b[5;1HMessages\u001b[4CFiles\u001b[7;1HQuit\r\n10%\r20%\r\nabX\bc\r\n!|c0F|R0A0AHA90|\r\nend")
        assertEquals("Welcome\nCaf\u00e9 \u2554\u2550\u2557\n\nMessages    Files\nQuit\n10%\n20%\nabc\nend\n", s.end())
    }

    @Test
    fun textForm_aSixelPictureCutOff_losesNoTextAfterIt() {
        fun plain(s: String, sixel: Boolean): String {
            val p = PlainText(Charset.CP437, sixel)
            s.forEach { p.accept(it.code) }
            return p.finish().trim()
        }
        for (end in listOf("\u0018", "\u001a", "\u001b[0m", "\u001b\\")) {
            assertEquals("hello", plain("\u001bP0;1q~~~${end}hello", true), end)
        }
        assertEquals("", plain("\u001bPq~\u0007hello", true), "BEL does not end a picture")
        assertEquals("world", plain("\u001bPq~\u0018hello\u0007world", false), "without Sixel, only BEL or ESC \\")
        assertEquals("", plain("\u001bPq~\u001b[0mhello", false))
        assertEquals("", plain("\u001b]0;t\u0018hello", true), "other strings are as before")
    }

    @Test
    fun textForm_readsUtf8Boards_alsoWhenACharacterIsSplit() {
        val s = Session(LogForm.TEXT, charset = Charset.UTF_8)
        val b = "na\u00efve \u4e2d\u6587 \uD83D\uDE80\r\n".toByteArray(Charsets.UTF_8)
        for (z in b) s.board(byteArrayOf(z))
        s.board(byteArrayOf(0xC3.toByte(), 0x28))
        assertEquals("na\u00efve \u4e2d\u6587 \uD83D\uDE80\n\uFFFD(\n", s.end())
    }

    // ---- passwords ----

    /** Both forms, a board that echoes in clear, each way of typing. Nothing of the password; the rest is there. */
    @Test
    fun anEchoedPassword_isNeverWritten() {
        for (form in LogForm.entries) for (masked in listOf(true, false)) {
            // A question RIPley knows. With the hidden entry also one it does not.
            for (question in if (masked) listOf("Password: ", "Secret word? ") else listOf("Password: ")) {
                val s = Session(form)
                s.board("Login: guest\r\n$question")
                if (masked) s.tap.gate.maskedEntry(true)
                s.types(masked)
                if (masked) s.tap.gate.maskedEntry(false)
                for (c in secret) s.board("$c")
                s.board("\r\nYou typed $secret, thanks.\r\nMain menu\r\n")
                s.now += SecretGate.SETTLE_MS
                s.types()
                s.board("Later text\r\n")
                val text = s.end()
                val at = "$form $masked $question"
                assertFalse(secret in text, "$at: $text")
                assertFalse(secret.take(3) in text, "$at: $text")
                assertTrue("Login: guest" in text && "Later text" in text, "$at: $text")
                assertEquals(form == LogForm.TEXT, SessionLog.NOT_SAVED in text)
            }
        }
    }

    /** Typed ahead: the echo is in the same block as the question, before RIPley could have known. */
    @Test
    fun anEchoInTheSameBlockAsTheQuestion_isNotWritten() {
        for (form in LogForm.entries) {
            val s = Session(form)
            s.board("Your password: $secret\r\nWelcome back\r\nMenu\r\n")
            val text = s.end()
            assertFalse(secret in text, text)
            assertTrue("Your password" in text && "Menu" in text, text)
        }
    }

    /** Control for the tests above: without a question or a hidden entry the same echo is written. */
    @Test
    fun anOrdinaryEcho_isWritten() {
        for (form in LogForm.entries) {
            val s = Session(form)
            s.board("Name: ")
            s.types()
            s.board("$secret\r\nHello\r\n")
            assertTrue("Name: $secret" in s.end())
        }
    }

    /** The gate alone: every step of the rule, and that the same step without the secret opens it. */
    @Test
    fun theGate_opensOnlyAfterTheUserMovedOn() {
        var now = 0L
        val g = SecretGate { now }
        assertTrue(g.open)
        g.maskedEntry(true)
        assertFalse(g.open)
        g.maskedEntry(false) // cancelled: nothing was sent
        assertTrue(g.open)

        g.userSends(masked = true)
        assertFalse(g.open)
        now += 60_000
        assertFalse(g.open, "time alone")
        g.userSends(masked = false) // "Without Enter", then the Enter key: the echo can still be on its way
        assertFalse(g.open, "no line end from the board yet")
        g.lineEnd()
        assertFalse(g.open, "a line end alone")
        g.userSends(masked = false)
        assertTrue(g.open)

        // A line end that was already on its way, and a very quick key.
        g.userSends(masked = true)
        g.lineEnd()
        g.userSends(masked = false)
        assertFalse(g.open, "too soon")
        now += SecretGate.SETTLE_MS
        g.userSends(masked = false)
        assertTrue(g.open)

        // Sent while the question is up: the same as a hidden entry.
        g.screen(promptNow = true)
        assertFalse(g.open)
        g.userSends(masked = false)
        g.screen(promptNow = false)
        assertFalse(g.open)
        // A question that nobody answered closes the gate only while it is there.
        val h = SecretGate { now }
        h.screen(promptNow = true)
        h.screen(promptNow = false)
        assertTrue(h.open)
    }

    /** Saving that starts after the password went out must know about it. */
    @Test
    fun savingThatStartsMidLogin_startsClosed() {
        for (form in LogForm.entries) {
            val s = Session(form, start = false)
            s.board("Password: ")
            assertTrue(s.tap.gate.atPrompt)
            s.types()
            s.save()
            s.board("$secret\r\nno, $secret is wrong\r\n")
            assertEquals(true, (s.state as LogState.Saving).paused)
            assertFalse(secret in s.end())
        }
    }

    /** The quick check on the grid is the same rule as the one that hides the composer. */
    @Test
    fun theGridCheck_agreesWithTheRowCheck() {
        val words = listOf("Password:", "PASSWD", "pin:", "PW: ", "Mot de Passe", "hello", "pass", "word", "   ", "pass word", "Kennwort", "\u00a0")
        val r = Random(4)
        var yes = 0
        repeat(4000) {
            val rows = if (it % 2 == 0) 25 else 50
            val cols = if (it % 3 == 0) 132 else 80
            val g = CharArray(rows * cols) { ' ' }
            repeat(r.nextInt(4)) {
                val w = words.random(r)
                val at = r.nextInt(rows) * cols + (cols - w.length) * r.nextInt(2)
                for (i in w.indices) g[at + i] = w[i]
            }
            val cursor = r.nextInt(-1, rows + 1)
            val slow = PasswordPrompt.detect(PasswordPrompt.rows(g, cols), cursor)
            assertEquals(slow, PasswordPrompt.detect(g, cols, cursor))
            if (slow) yes++
        }
        assertTrue(yes in 100..3900, "one-sided population: $yes")
    }

    // ---- storage ----

    @Test
    fun aFullDisk_endsTheFileWithAReason_andKeepsWhatWasWritten() {
        val s = Session(LogForm.ANSI, Memory(failAfter = 10))
        s.board("12345678")
        await { s.sink.out.size() == 8 }
        s.board("abcdefgh")
        await { s.state == LogState.Ended(8, LogFault.STORAGE) }
        assertFalse(s.sink.discarded)
        s.board("the session goes on") // no exception, nothing more is written
        s.log.stop()
        assertEquals("12345678", s.sink.text)
        assertEquals(LogState.Ended(8, LogFault.STORAGE), s.state)
    }

    @Test
    fun aRevokedDocument_endsAtOnce_andItsEmptyFileIsRemoved() {
        val s = Session(LogForm.TEXT, Memory(refuse = true))
        await { s.state == LogState.Ended(0, LogFault.STORAGE) }
        assertTrue(s.sink.discarded)
        s.board("still here\r\n")
    }

    @Test
    fun theSizeIsBounded_andTextIsNotCutInsideACharacter() {
        val s = Session(LogForm.ANSI, max = 100)
        repeat(5) { s.board("x".repeat(30)) }
        await { s.state == LogState.Ended(100, LogFault.LIMIT) }
        assertEquals(100, s.sink.out.size())
        val t = Session(LogForm.TEXT, max = 4)
        t.board("ab\u00c9\u00c9\r\n") // 1 + 1 + 3 + 3 bytes and the line end
        await { t.state == LogState.Ended(2, LogFault.LIMIT) }
        assertEquals("ab", t.sink.text)
    }

    /** Storage that hangs: the network side never waits and the memory stays bounded. */
    @Test
    fun slowStorage_endsTheFile_notTheSession() {
        val hold = CountDownLatch(1)
        val s = Session(LogForm.ANSI, Memory(hold = hold), queued = 4)
        val began = System.nanoTime()
        repeat(200) { s.board("block $it\r\n") }
        assertTrue(System.nanoTime() - began < TimeUnit.SECONDS.toNanos(5))
        assertEquals(LogFault.TOO_SLOW, (s.state as LogState.Ended).fault)
        hold.countDown()
        await { s.sink.committed }
        assertTrue(s.sink.text.startsWith("block 0\r\nblock 1\r\n"))
    }
}
