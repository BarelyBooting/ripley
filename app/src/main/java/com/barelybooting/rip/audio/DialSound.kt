package com.barelybooting.rip.audio

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * A modem placing a call, made up here from plain tones and noise: dial tone, seven digits, a ring, the answer tone
 * and the two modems finding each other. The digits are 555-0154, a number set aside for fiction.
 */
object DialSound {
    private const val NUMBER = "5550154"
    private val LOW = doubleArrayOf(697.0, 770.0, 852.0, 941.0)
    private val HIGH = doubleArrayOf(1209.0, 1336.0, 1477.0)

    /** How long [render] plays (DialSoundTest checks it). */
    const val MS = 5995L

    fun render(): ShortArray {
        val out = ArrayList<ShortArray>()
        out += tone(700, 350.0, 440.0)
        for (c in NUMBER) {
            val key = if (c == '0') 10 else c - '1'
            out += tone(80, LOW[key / 3], HIGH[key % 3])
            out += silence(55)
        }
        out += silence(250)
        out += tone(900, 440.0, 480.0)
        out += silence(250)
        out += tone(700, 2100.0)
        for (i in 0 until 6) out += tone(75, if (i % 2 == 0) 1200.0 else 2400.0)
        out += tone(300, 1650.0, 1850.0)
        out += hiss(1500)
        val all = ShortArray(out.sumOf { it.size })
        var at = 0
        for (p in out) { p.copyInto(all, at); at += p.size }
        return all
    }

    private fun silence(ms: Int) = ShortArray(ms * Synth.RATE / 1000)

    private fun tone(ms: Int, vararg hz: Double) = shaped(ms) { t -> hz.sumOf { sin(2 * PI * it * t) } / hz.size }

    /** Noise on a carrier, as the end of a handshake sounds. The same every time. */
    private fun hiss(ms: Int): ShortArray {
        val r = Random(1200)
        var low = 0.0
        return shaped(ms) { t ->
            low += 0.45 * (r.nextDouble(-1.0, 1.0) - low)
            low + 0.25 * sin(2 * PI * 1800 * t)
        }
    }

    /** Short ramps at both ends, so nothing clicks. */
    private fun shaped(ms: Int, wave: (Double) -> Double): ShortArray {
        val n = ms * Synth.RATE / 1000
        val ramp = Synth.RATE * 4 / 1000
        return ShortArray(n) { i ->
            val gain = minOf(1.0, (i + 1.0) / ramp, (n - i).toDouble() / ramp)
            (wave(i.toDouble() / Synth.RATE).coerceIn(-1.0, 1.0) * gain * Synth.LEVEL).roundToInt().toShort()
        }
    }
}
