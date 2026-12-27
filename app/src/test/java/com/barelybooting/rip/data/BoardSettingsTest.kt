package com.barelybooting.rip.data

import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.TermSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BoardSettingsTest {
    private val board = SavedBbs(
        "id", "Example", "bbs.example", 23, false, GraphicsMode.ANSI_ONLY,
        size = TermSize.S132X50, charset = Charset.UTF_8,
    )

    @Test fun sizeAndCharset_surviveSavingAndReachTheSession() {
        val back = SavedBbsCodec.decode(SavedBbsCodec.encode(listOf(board))).single()
        assertEquals(board, back)
        assertEquals(TermSize.S132X50, back.toProfile().size)
        assertEquals(Charset.UTF_8, back.toProfile().charset)
    }

    @Test fun listsFromOlderVersions_andUnknownNames_getTheDefaults() {
        val line = SavedBbsCodec.encode(listOf(board)).lines()[1].split('\t')
        for (fields in listOf(line.take(10), line.take(11), line.take(11) + listOf("S9X9", "EBCDIC"))) {
            val b = SavedBbsCodec.decode(SavedBbsCodec.HEADER + "\n" + fields.joinToString("\t")).single()
            assertEquals(TermSize.S80X25, b.size)
            assertEquals(Charset.CP437, b.charset)
        }
    }
}
