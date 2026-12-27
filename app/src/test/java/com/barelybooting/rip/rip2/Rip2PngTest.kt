package com.barelybooting.rip.rip2

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Not a check: a way to run [Rip2Png] through Gradle. */
class Rip2PngTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "RIP2_PNG_IN", matches = ".+")
    fun writePictures() = Rip2Png.main(arrayOf(System.getenv("RIP2_PNG_IN"), System.getenv("RIP2_PNG_OUT")))
}
