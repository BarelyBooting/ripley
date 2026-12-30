package com.barelybooting.rip.rip2

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Text behind a picture that is still being drawn stays behind it. */
class Rip2OrderTest {
    private var now = 1000L
    private val engine = Rip2Engine(clock = { now }).also { it.drainText() }
    private val shown = StringBuilder()
    private val order = Rip2Order(engine, { shown.append(it.toChar()) }) { b ->
        engine.feed(b)
        engine.drainText()?.let { shown.append('<').append(it.length).append('>') }
    }

    private fun rip(s: String) = order.rip((s + "\r\n").toByteArray())
    private fun text(s: String) = s.forEach { order.plain(it.code) }
    private fun turn() {
        engine.tick(now)
        engine.drainText()?.let { shown.append('<').append(it.length).append('>') }
        while (order.resume()) Unit
    }

    /** A pause of a second, then a reset, which clears the text window: the clear must not follow the newer text. */
    private val pauseThenReset = "!|3D001O|*"

    @Test
    fun textWaitsForThePictureBeforeIt() {
        text("a")
        rip(pauseThenReset)
        text("b")
        rip(pauseThenReset)
        text("c")
        assertEquals("a", shown.toString())
        now += 1001
        turn()
        assertEquals("a<N>b", shown.replace(Regex("<\\d+>"), "<N>"))
        now += 1001
        turn()
        assertEquals("a<N>b<N>c", shown.replace(Regex("<\\d+>"), "<N>"))
        assertFalse(engine.waiting)
        text("d")
        assertEquals('d', shown.last(), "nothing waits: text goes straight through")
    }

    @Test
    fun theEndOfTheCall_orTooMuchWaiting_showsEverything() {
        rip(pauseThenReset)
        text("b")
        rip(pauseThenReset)
        text("c")
        order.finish()
        assertEquals("<N>b<N>c", shown.replace(Regex("<\\d+>"), "<N>"))
        shown.setLength(0)
        rip(pauseThenReset)
        val much = "x".repeat(600 * 1024)
        text(much)
        assertEquals(much.length, shown.count { it == 'x' })
        assertFalse(engine.waiting)
    }

    /** A turn can leave parts waiting with no wake time of the engine's own, so whoever drops the next turn must post one. */
    @Test
    fun partsCanWaitWhileTheEngineAsksForNoTurn() {
        rip(pauseThenReset)
        text("b")
        rip("!|*")
        text("c")
        now += 1001
        engine.tick(now)
        engine.drainText()
        assertTrue(order.resume())
        assertFalse(engine.waiting)
        assertEquals(-1L, engine.nextWakeMillis())
        assertTrue(order.waits)
        while (order.resume()) Unit
        assertFalse(order.waits)
    }

    /** While the session is saved nothing waits, so a password question reaches the gate before the next byte. */
    @Test
    fun catchingUp_leavesNothingWaiting() {
        rip(pauseThenReset)
        order.catchUp()
        text("Password: ")
        assertEquals("<N>Password: ", shown.replace(Regex("<\\d+>"), "<N>"))
        assertFalse(engine.waiting)
        val before = shown.toString()
        order.catchUp()
        assertEquals(before, shown.toString(), "nothing to catch up with: no turn of the engine")
    }
}
