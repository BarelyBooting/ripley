package com.barelybooting.rip.transport

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Owner ruling D-037: one test per owner point (the four points are quoted in QUALIFICATION.md). */
class OutboxTest {
    private val query = "RIPSCRIP015410".toByteArray()

    private fun drain(o: Outbox): List<String> {
        val out = ArrayList<String>()
        while (true) out.add(String(o.take(0) ?: return out, Charsets.ISO_8859_1))
    }

    /** Point 1: user input keeps its order and is never merged or dropped, even when it repeats and replies interleave. */
    @Test
    fun userInputKeepsOrder_andIsNeverMergedOrDropped() {
        val o = Outbox()
        val expected = ArrayList<String>()
        for (i in 0 until 100) {
            val key = if (i % 3 == 0) "\r" else "k$i"
            assertTrue(o.offerUser(key.toByteArray()))
            expected.add(key)
            if (i % 10 == 0 && o.offerReply(query) == Outbox.Reply.QUEUED) expected.add(String(query))
        }
        assertEquals(expected, drain(o))
        assertEquals(34, expected.count { it == "\r" })
    }

    /** Point 2: only a reply identical to one still waiting is merged; different replies and later ones are sent. */
    @Test
    fun onlyIdenticalWaitingRepliesMerge() {
        val o = Outbox()
        assertEquals(Outbox.Reply.QUEUED, o.offerReply(query))
        assertEquals(Outbox.Reply.MERGED, o.offerReply(query))
        assertEquals(Outbox.Reply.QUEUED, o.offerReply("\u001b[5;10R".toByteArray()))
        assertEquals(Outbox.Reply.QUEUED, o.offerReply("\u001b[5;11R".toByteArray()))
        assertEquals(listOf("RIPSCRIP015410", "\u001b[5;10R", "\u001b[5;11R"), drain(o))
        // once the first answer has left, the same query asked again gets its own answer
        assertEquals(Outbox.Reply.QUEUED, o.offerReply(query))
        assertEquals(1, o.size())
    }

    /** Point 3: sustained remote traffic cannot grow memory without limit (identical flood, then distinct flood). */
    @Test
    fun remoteTrafficStaysBounded() {
        val o = Outbox(userLimit = 128, replyLimit = 32)
        repeat(100_000) { o.offerReply(query) }
        assertEquals(1, o.size())
        assertEquals(99_999L, o.merged)
        var refused = 0
        for (i in 0 until 100_000) if (o.offerReply("\u001b[$i;1R".toByteArray()) == Outbox.Reply.REFUSED) refused++
        assertEquals(32, o.size())
        assertEquals(100_000 - 31, refused)
    }

    /**
     * Point 4: when the connection cannot take writes, user input is refused once the bound is reached (the caller
     * then ends the session with a visible status), never buffered without limit, and waiting replies never use up
     * the user's room.
     */
    @Test
    fun unwritableConnectionRefusesUserInputAtTheBound() {
        val o = Outbox(userLimit = 128, replyLimit = 32)
        for (i in 0 until 32) assertEquals(Outbox.Reply.QUEUED, o.offerReply("r$i".toByteArray()))
        for (i in 0 until 128) assertTrue(o.offerUser("u$i".toByteArray()), "user write $i refused early")
        assertFalse(o.offerUser("one too many".toByteArray()))
        assertEquals(160, o.size())
        o.close()
        assertFalse(o.offerUser("after close".toByteArray()))
        assertNull(o.take(0))
    }
}
