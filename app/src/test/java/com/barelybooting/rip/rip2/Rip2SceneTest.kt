package com.barelybooting.rip.rip2

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The scenes that RIPterm 2.30 was measured with (tests/rip2/scenes). Its pictures are not in the repository; compare by
 * eye or by pixel with [Rip2Png]. Here: every scene draws, without a fault, and the same however the bytes are cut.
 */
class Rip2SceneTest {
    @Test
    fun measuringScenes() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "tests/rip2/scenes") }.first { it.isDirectory }
        val scenes = dir.listFiles { f -> f.extension == "rip" }!!.sorted()
        assertTrue(scenes.isNotEmpty(), "no scenes in $dir")
        for (f in scenes) {
            val bytes = f.readBytes()
            val whole = Rip2Png.draw(bytes)
            assertEquals(0, whole.faults, f.name)
            val a = IntArray(640 * 480).also(whole::snapshot)
            assertTrue(a.any { it != -0x1000000 } || f.name.startsWith("e4_reset"), "${f.name} drew nothing")
            var now = 0L
            val e = Rip2Engine(clock = { now })
            for (i in bytes.indices step 5) e.feed(bytes.copyOfRange(i, minOf(i + 5, bytes.size)))
            while (e.nextWakeMillis() >= 0) {
                now = maxOf(now + 1, e.nextWakeMillis())
                e.tick(now)
            }
            assertEquals(a.contentHashCode(), IntArray(640 * 480).also(e::snapshot).contentHashCode(), f.name)
        }
    }
}
