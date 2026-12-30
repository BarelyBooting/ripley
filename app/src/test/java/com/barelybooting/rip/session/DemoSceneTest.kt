package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DemoSceneTest {
    @Test fun everyLineIsOneRipLineOfPlainAscii() {
        val lines = DemoScene.rip.trimEnd().split("\r\n")
        assertTrue(lines.size > 10)
        for (l in lines) assertTrue(l.startsWith("!|") && l.length < 256 && l.all { it in ' '..'~' }, l)
    }

    @Test fun theSceneSaysWhichRipItIs() {
        assertTrue("RIP 1.54" in DemoScene.rip)
    }

    /** A RIP line counts only at the start of a line: without the break before it the palette prints as text. */
    @Test
    fun everyRipLineIsTakenAsRip_andTheTextStaysClean() {
        val text = StringBuilder()
        val rip = java.io.ByteArrayOutputStream()
        val mux = com.barelybooting.rip.protocol.RipMux("RIPSCRIP015410", { text.append(it.toChar()) }, { rip.write(it) }, {})
        DemoScene.all.toByteArray(Charsets.US_ASCII).forEach { mux.accept(it.toInt()) }
        assertTrue("!|" !in text && "|" !in text, text.toString())
        assertTrue(rip.toString("US-ASCII").startsWith("!|*"))
    }
}
