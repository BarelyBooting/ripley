package com.barelybooting.rip.audio

import com.barelybooting.rip.protocol.Note
import kotlin.math.roundToInt

/** A square wave like the PC speaker's, as 16-bit mono PCM. */
object Synth {
    const val RATE = 22050

    /** Well below full scale: a full-scale square wave is very loud. */
    const val LEVEL = 5000

    /** Attack and release, so a note starts and stops without a click. */
    private const val RAMP = RATE * 4 / 1000

    fun render(note: Note): ShortArray {
        val on = if (note.hz > 0) samples(note.soundMs) else 0
        val total = samples(note.soundMs + note.restMs)
        val pcm = ShortArray(total)
        val step = note.hz / RATE
        var phase = 0.0
        val ramp = minOf(RAMP, on / 2).coerceAtLeast(1)
        for (i in 0 until minOf(on, total)) {
            val gain = minOf(1.0, (i + 1).toDouble() / ramp, (on - i).toDouble() / ramp)
            pcm[i] = ((if (phase < 0.5) -LEVEL else LEVEL) * gain).roundToInt().toShort()
            phase += step
            phase -= phase.toInt()
        }
        return pcm
    }

    private fun samples(ms: Double): Int = (ms * RATE / 1000).roundToInt()
}
