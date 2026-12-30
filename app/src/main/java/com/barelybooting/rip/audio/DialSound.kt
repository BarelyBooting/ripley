package com.barelybooting.rip.audio

import android.content.res.AssetManager
import com.barelybooting.rip.data.ModemSpeed
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A modem placing a call and connecting: real calls between two D-Modem software modems, one for each kind of modem
 * the speeds stand for (tools/dialsound/README.md). Only the dial tone and the ring are made up. The number dialed is
 * 555-0154, set aside for fiction.
 */
object DialSound {
    /** The recordings' rate. They are mono mu-law, a byte for each sample. */
    const val RATE = 8000

    /** The recording for [speed]: V.22bis at 2400, V.32bis at 9600 and 14,400, V.34 above. */
    fun file(speed: ModemSpeed) = when (speed) {
        ModemSpeed.B2400 -> "dial-v22.ul"
        ModemSpeed.B9600, ModemSpeed.B14400 -> "dial-v32.ul"
        else -> "dial-v34.ul"
    }

    /** The sound for [speed] at [Synth.RATE], or null when it cannot be read: a call must not fail for want of it. */
    fun load(assets: AssetManager, speed: ModemSpeed): ShortArray? = try {
        render(assets.open("sounds/" + file(speed)).use { it.readBytes() })
    } catch (e: IOException) {
        null
    }

    fun ms(pcm: ShortArray) = pcm.size * 1000L / Synth.RATE

    /** One mu-law byte as a 16-bit sample (G.711). */
    fun decode(b: Byte): Int {
        val u = b.toInt().inv() and 0xFF
        val m = (((u and 15) shl 3) + 132 shl (u shr 4 and 7)) - 132
        return if (u and 0x80 != 0) -m else m
    }

    /** [ulaw] decoded and brought to [Synth.RATE] with a short windowed sinc, so no whistle is added above 4 kHz. */
    fun render(ulaw: ByteArray): ShortArray {
        val x = IntArray(ulaw.size) { decode(ulaw[it]) }
        val taps = Array(PHASES) { p ->
            DoubleArray(2 * HALF) { i ->
                val t = i - HALF + 1 - p.toDouble() / PHASES
                val s = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t)
                s * (0.5 + 0.5 * cos(PI * t / (HALF + 1)))
            }
        }
        return ShortArray((ulaw.size.toLong() * Synth.RATE / RATE).toInt()) { n ->
            val at = n.toLong() * RATE * PHASES / Synth.RATE
            val k = taps[(at % PHASES).toInt()]
            val from = (at / PHASES).toInt() - HALF + 1
            var v = 0.0
            for (i in k.indices) v += k[i] * (x.getOrNull(from + i) ?: 0)
            v.roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private const val HALF = 8
    private const val PHASES = 441 // 8000 to 22,050 Hz is 160 to 441: every output sample falls on one
}
