package com.barelybooting.rip.data

import com.barelybooting.rip.session.GraphicsMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class QuickTextsTest {
    private fun q(id: String, text: String = "text $id", board: String? = null, label: String = "", enter: Boolean = true) =
        QuickText(id, label, text, enter, board)

    @Test
    fun codec_roundTrips_andSkipsDamagedLines() {
        val list = listOf(q("a", "50% off\\ a|b", label = "Sale"), q("b", "x", board = "board-1", enter = false))
        assertEquals(list, QuickTextCodec.decode(QuickTextCodec.encode(list)))
        val lines = QuickTextCodec.encode(list).trimEnd('\n').split('\n').toMutableList()
        lines.add(2, "junk")
        lines.add("id\t\t\t1\t") // no text
        assertEquals(list, QuickTextCodec.decode(lines.joinToString("\n")))
        assertEquals(emptyList<QuickText>(), QuickTextCodec.decode(null))
        assertEquals(emptyList<QuickText>(), QuickTextCodec.decode("ripley-quick-texts 9\na\t\tx\t1\t"))
    }

    @Test
    fun aText_isOneShortLineWithoutControlCharacters() {
        assertEquals("ab c", QuickTexts.clean("a\u001b\r\nb c\u202e\u0007", 100))
        assertEquals(QuickTexts.MAX_TEXT, QuickTexts.clean("x".repeat(5000), QuickTexts.MAX_TEXT).length)
        // A cut never leaves half of a character pair.
        assertEquals("x", QuickTexts.clean("x\uD83D\uDE80", 2))
        assertEquals("caf\u00e9 \uD83D\uDE80", QuickTexts.clean("caf\u00e9 \uD83D\uDE80", 100))
        assertNull(QuickTexts.make("id", "Label", " ", true, null))
        assertNull(QuickTexts.make("id", "Label", "\r\n", true, null))
        assertEquals(q("id", " hi ", label = "L"), QuickTexts.make("id", " L ", " hi ", true, null))
    }

    @Test
    fun theNumber_isBoundedPerBoardAndForAllBoards() {
        var list = emptyList<QuickText>()
        repeat(QuickTexts.MAX_PER_SCOPE + 5) { list = QuickTexts.upsert(list, q("g$it")) }
        assertEquals(QuickTexts.MAX_PER_SCOPE, list.size)
        assertFalse(QuickTexts.room(list, null))
        assertTrue(QuickTexts.room(list, "b1"))
        list = QuickTexts.upsert(list, q("b", board = "b1"))
        assertEquals(QuickTexts.MAX_PER_SCOPE + 1, list.size)
        // Editing one in a full scope still works.
        assertEquals("new", QuickTexts.upsert(list, q("g3", "new")).first { it.id == "g3" }.text)
        // Moving one into a full scope does not.
        assertEquals(list, QuickTexts.upsert(list, q("b")))
    }

    @Test
    fun aSession_seesItsBoardsTextsThenTheGlobalOnes_andNoOtherBoards() {
        val list = listOf(q("g"), q("other", board = "b2"), q("mine", board = "b1"))
        assertEquals(listOf("mine", "g"), QuickTexts.forBoard(list, "b1").map { it.id })
        assertEquals(listOf("g"), QuickTexts.forBoard(list, null).map { it.id })
        assertEquals(listOf("g", "other"), QuickTexts.boardDeleted(list, "b1").map { it.id })
        assertEquals(listOf("other", "mine"), QuickTexts.delete(list, "g").map { it.id })
    }

    /** Refused in every state where the text could land in a password question or in a file transfer. */
    @Test
    fun sending_isRefusedWhileThePasswordQuestionIsUp() {
        for (masked in listOf(true, false)) for (prompt in listOf(true, false)) for (busy in listOf(true, false)) {
            assertEquals(!masked && !prompt && !busy, QuickTexts.maySend(maskedOpen = masked, atPasswordPrompt = prompt, transferBusy = busy))
        }
    }

    /** Neither the storage check in About nor a saved board can carry a quick text. */
    @Test
    fun diagnostics_doNotShowQuickTexts() {
        val dir = File(System.getProperty("java.io.tmpdir"), "quick-${System.nanoTime()}")
        try {
            val f = File(dir, "datastore/quick_texts.preferences_pb").apply { parentFile.mkdirs() }
            f.writeText("my-handle-quick")
            assertFalse(StorageDiagnostics.lines(dir, 1, 1, 1, null, 1).any { "my-handle-quick" in it || "quick_texts" in it })
        } finally {
            dir.deleteRecursively()
        }
        val main = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/barelybooting/rip") }.first { it.isDirectory }
        for (n in listOf("data/StorageDiagnostics.kt", "ui/ReportText.kt", "ui/ReportDialog.kt", "ui/ReportLaunch.kt", "ui/AboutScreen.kt", "session/SessionService.kt")) {
            assertFalse("QuickText" in File(main, n).readText(), n)
        }
        val stored = SavedBbsCodec.encode(listOf(SavedBbs("b1", "", "bbs.example", 23, false, GraphicsMode.ANSI_ONLY)))
        assertFalse("quick" in stored)
    }
}
