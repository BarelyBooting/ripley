package com.barelybooting.rip.audio

import com.barelybooting.rip.data.ModemSpeed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.sin

class DialSoundTest {
    private fun asset(speed: ModemSpeed) =
        listOf("src/main/assets/sounds", "app/src/main/assets/sounds").map { File(it, DialSound.file(speed)) }.first { it.exists() }.readBytes()

    /** How strong [hz] is in [pcm] from [at] seconds, for 0.2 s. */
    private fun level(pcm: ShortArray, at: Double, hz: Double): Double {
        val n = Synth.RATE / 5
        val from = (at * Synth.RATE).toInt()
        var a = 0.0
        var b = 0.0
        for (i in 0 until n) {
            val w = 2 * PI * hz * i / Synth.RATE
            a += pcm[from + i] * cos(w)
            b += pcm[from + i] * sin(w)
        }
        return hypot(a, b) * 2 / n
    }

    @Test fun everySpeedHasACallOfTenToFifteenSeconds() {
        for (s in ModemSpeed.entries) {
            val pcm = DialSound.render(asset(s))
            assertTrue(DialSound.ms(pcm) in 10_000L..15_000L, "$s: ${DialSound.ms(pcm)} ms")
            assertTrue(pcm.maxOf { abs(it.toInt()) } in Synth.LEVEL..2 * Synth.LEVEL, "$s")
        }
    }

    @Test fun theDialToneTheRingAndTheAnswerToneAreWhereTheyShouldBe() {
        for (s in ModemSpeed.entries) {
            val pcm = DialSound.render(asset(s))
            assertTrue(level(pcm, 0.3, 350.0) > 800 && level(pcm, 0.3, 440.0) > 800, "$s: dial tone")
            assertTrue(level(pcm, 3.5, 440.0) > 800 && level(pcm, 3.5, 480.0) > 800, "$s: ring")
            assertTrue(level(pcm, 5.0, 2100.0) > 800, "$s: answer tone")
            assertTrue(level(pcm, 0.3, 2100.0) < 100, "$s: no answer tone in the dial tone")
        }
    }

    @Test fun muLawDecodesAsG711Says() {
        assertEquals(0, DialSound.decode(0xFF.toByte()))
        assertEquals(32124, DialSound.decode(0x80.toByte()))
        assertEquals(-32124, DialSound.decode(0x00))
        assertEquals(8, DialSound.decode(0xFE.toByte()))
    }

    @Test fun nobodyWaitsForASoundThatIsOff() {
        val p = SoundPlayer({ error("nothing may open") }, { 0L })
        assertFalse(p.dial(ShortArray(10)))
        p.enabled = true
        p.foreground = false
        assertFalse(p.dial(ShortArray(10)))
    }
}
