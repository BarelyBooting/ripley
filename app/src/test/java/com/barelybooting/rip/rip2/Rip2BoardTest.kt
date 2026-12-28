package com.barelybooting.rip.rip2

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The board's own RIPscrip 2.0 screens (barely-bbs internal/ripscrip2, commit e04ed250, written by its TestSceneSizes with
 * RIP2_OUT). How they look was compared with RIPterm 2.30 by picture; here: what a finger on them sends.
 */
class Rip2BoardTest {
    private fun scene(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/rip2/board/$name.rip")) { "$name is missing" }.readBytes()

    private fun Rip2Engine.sends(x: Int, y: Int) = tap(x, y)?.toString(Charsets.ISO_8859_1)

    /** The middle of every mouse field and mouse button in the scene, with the text it must send. */
    private fun targets(scene: ByteArray): List<Triple<Int, Int, String>> {
        fun n(s: String, i: Int) = s.substring(2 * i, 2 * i + 2).toInt(36)
        return scene.toString(Charsets.ISO_8859_1).split("|", "\r\n").mapNotNull { c ->
            val s = c.drop(2)
            when {
                c.startsWith("1M") -> Triple((n(s, 1) + n(s, 3)) / 2, (n(s, 2) + n(s, 4)) / 2, s.substring(17))
                c.startsWith("1U") -> Triple((n(s, 0) + n(s, 2)) / 2, (n(s, 1) + n(s, 3)) / 2, s.substringAfterLast("<>"))
                else -> null
            }
        }.map { it.copy(third = it.third.replace("^M", "\r")) }
    }

    private fun checkTaps(name: String): Set<String> {
        val bytes = scene(name)
        val e = Rip2Png.draw(bytes)
        assertEquals(0, e.faults)
        val all = targets(bytes)
        assertTrue(all.isNotEmpty(), "$name has nothing to tap")
        // The scene's frame is 640x480, so its numbers are pixels.
        for ((x, y, text) in all) assertEquals(text, e.sends(x, y), "$name at $x,$y")
        assertEquals(null, e.sends(0, 0), "$name outside every field")
        return all.map { it.third }.toSet()
    }

    @Test
    fun mainMenu_everyFieldSendsItsKey() =
        assertEquals("MDCFNBWSLURVPO?XG".map { "$it\r" }.toSet(), checkTaps("main-menu"))

    @Test
    fun lab_everyFieldAndButtonSendsItsText() =
        assertEquals(setOf("CORNER\r", "SMALL\r", "BUTTON\r", "ROUND\r", "Q\r"), checkTaps("lab"))

    @Test
    fun theOtherScreens() {
        for (n in listOf("short-menu", "welcome", "lobby-cave", "lobby-dragon", "lobby-dungeon", "lobby-forest", "lobby-kingdom", "lobby-plain", "lobby-space")) checkTaps(n)
    }

    @Test
    fun lab_pausesBeforeItsLastCell() {
        var now = 0L
        val e = Rip2Engine(clock = { now })
        e.feed(scene("lab"))
        assertTrue(e.nextWakeMillis() > 0, "the last cell comes with |3D pauses")
        var turns = 0
        while (e.nextWakeMillis() >= 0) {
            now = maxOf(now + 1, e.nextWakeMillis())
            e.tick(now)
            turns++
        }
        assertTrue(turns >= 6 && now in 1000..5000, "$turns pauses, $now ms")
        assertNotNull(e.textWindow)
    }
}
