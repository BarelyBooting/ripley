package com.barelybooting.rip.ui

import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.GraphicsMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The lazy home list: sections flattened in order, with keys that stay with their board and never collide. */
class HomeRowsTest {

    private fun board(id: String, favourite: Boolean = false, last: Long = 0L) =
        SavedBbs(id, "board $id", "$id.invalid", 22, true, GraphicsMode.RIP_154, favourite = favourite, lastConnectedMs = last)

    @Test fun titlesAndBoards_areOneListInSectionOrder() {
        val rows = homeRows(listOf(board("c"), board("b", last = 5), board("a", favourite = true)))
        assertEquals(
            listOf("section-FAVOURITES", "bbs-a", "section-RECENT", "bbs-b", "section-SAVED", "bbs-c"),
            rows.map { it.key },
        )
    }

    @Test fun aBoardKeepsItsKey_whenItMovesToAnotherSection() {
        fun key(b: SavedBbs) = homeRows(listOf(b)).filterIsInstance<HomeRow.Board>().single().key
        assertEquals(key(board("x")), key(board("x", favourite = true)))
    }

    @Test fun aRepeatedId_stillGivesUniqueKeys() {
        val keys = homeRows(listOf(board("a"), board("a"), board("a", favourite = true))).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun ninetyBoards_giveNinetyRowsAndOneTitle() = assertEquals(91, homeRows((1..90).map { board("$it") }).size)
}
