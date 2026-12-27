package com.barelybooting.rip.audio

import com.barelybooting.rip.protocol.Note
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SynthTest {
    private val rate = Synth.RATE

    @Test
    fun aNoteHasItsLengthFrequencyAndRest() {
        val pcm = Synth.render(Note(440.0, 500.0, 100.0))
        assertEquals(rate * 6 / 10, pcm.size)
        val on = pcm.copyOfRange(0, rate / 2)
        // A rising edge per period.
        var rises = 0
        for (i in 1 until on.size) if (on[i - 1] < 0 && on[i] > 0) rises++
        assertTrue(abs(rises - 220) <= 2, "rises $rises")
        assertTrue(pcm.copyOfRange(rate / 2, pcm.size).all { it.toInt() == 0 })
    }

    @Test
    fun edgesAreSoftAndTheLevelIsModest() {
        val pcm = Synth.render(Note(1000.0, 100.0, 0.0))
        assertTrue(abs(pcm.first().toInt()) <= Synth.LEVEL / 20)
        assertTrue(abs(pcm.last().toInt()) <= Synth.LEVEL / 20)
        assertEquals(Synth.LEVEL, pcm.maxOf { abs(it.toInt()) })
        assertTrue(Synth.LEVEL < Short.MAX_VALUE / 3)
    }

    @Test
    fun aRestIsSilentAndATinyNoteDoesNotCrash() {
        assertTrue(Synth.render(Note(0.0, 0.0, 250.0)).all { it.toInt() == 0 })
        assertTrue(Synth.render(Note(4000.0, 0.01, 0.0)).size <= 1)
    }
}
