package com.barelybooting.rip.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class DialSoundTest {
    @Test fun lastsAsLongAsItSaysAndIsNeverLouderThanTheRest() {
        val pcm = DialSound.render()
        assertEquals(DialSound.MS.toDouble(), pcm.size * 1000.0 / Synth.RATE, 2.0)
        assertTrue(pcm.maxOf { abs(it.toInt()) } in Synth.LEVEL / 2..Synth.LEVEL)
    }

    @Test fun nobodyWaitsForASoundThatIsOff() {
        val p = SoundPlayer({ error("nothing may open") }, { 0L })
        assertFalse(p.dial())
        p.enabled = true
        p.foreground = false
        assertFalse(p.dial())
    }
}
