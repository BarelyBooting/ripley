package com.barelybooting.rip.protocol

import kotlin.math.pow

/** Bounds on what a board can make the phone play. */
object SoundLimits {
    /** The most bytes of one music string that are held before they are handed to the terminal. */
    const val MAX_STRING = 512

    /** A longer tune is cut off here. */
    const val MAX_TUNE_MS = 30_000.0
}

/** One square-wave tone and the silence after it. [hz] is 0 for a rest. */
data class Note(val hz: Double, val soundMs: Double, val restMs: Double)

data class Tune(val notes: List<Note>) {
    val ms: Double get() = notes.sumOf { it.soundMs + it.restMs }
}

/**
 * The music string of GW-BASIC and QBasic PLAY, as BBS "ANSI music" sends it. Tempo, octave, length and articulation
 * carry over from one string to the next, as they do in BASIC, so one of these lives as long as the session.
 *
 * Pitch and numbering are GW-BASIC's: octaves 0 to 6, octave 3 starts with middle C, the default is octave 4, and N1
 * to N84 count semitones from the bottom (N0 is a rest). SyncTERM numbers N from 0; BASIC's numbering is used here.
 * Defaults are T120 (quarter notes a minute, 32 to 255), L4 (1 to 64), MN. One dot makes a note half as long again
 * and further dots add nothing (as SyncTERM documents). MF and MB both play in the background: the screen never
 * waits for sound. V (volume, not part of PLAY) is read and ignored.
 */
class Mml {
    private var tempo = 120
    private var octave = 4
    private var length = 4

    /** The share of a note's time that sounds: MN 7/8, ML all of it, MS 3/4. */
    private var sounding = 7.0 / 8

    /** [body] has passed [MusicGrammar]. [implicitM] is for the old ESC [ M form, where the M may be left out. */
    fun play(body: String, implicitM: Boolean): Tune {
        var s = body.filter { it != ' ' }.uppercase()
        if (implicitM && s.isNotEmpty() && (s[0] in "BFLS" || (s[0] == 'N' && s.getOrNull(1)?.isDigit() != true))) s = "M$s"
        val notes = ArrayList<Note>()
        var total = 0.0
        var i = 0

        /** Digits at [i], saturating, or null when there are none. */
        fun number(): Int? {
            var v: Int? = null
            while (i < s.length && s[i] in '0'..'9') {
                v = minOf((v ?: 0) * 10 + (s[i] - '0'), 100_000)
                i++
            }
            return v
        }

        fun dotted(ms: Double): Double {
            var dot = false
            while (i < s.length && s[i] == '.') {
                dot = true
                i++
            }
            return if (dot) ms * 1.5 else ms
        }

        fun whole(): Double = 240_000.0 / tempo

        fun add(semitone: Int?, ms: Double) {
            val room = SoundLimits.MAX_TUNE_MS - total
            if (room <= 0) return
            val time = minOf(ms, room)
            val on = if (semitone == null) 0.0 else time * sounding
            val hz = if (semitone == null) 0.0 else 440.0 * 2.0.pow((semitone - A_OF_OCTAVE_3) / 12.0)
            notes.add(Note(hz, on, time - on))
            total += time
        }

        while (i < s.length && total < SoundLimits.MAX_TUNE_MS) {
            val c = s[i++]
            when (c) {
                in 'A'..'G' -> {
                    var semitone = octave * 12 + STEPS[c - 'A']
                    while (i < s.length && s[i] in "#+-") semitone += if (s[i++] == '-') -1 else 1
                    val l = number()?.takeIf { it > 0 }?.coerceAtMost(64) ?: length
                    add(semitone.coerceIn(0, 83), dotted(whole() / l))
                }
                'P', 'R' -> {
                    val l = number()?.takeIf { it > 0 }?.coerceAtMost(64) ?: length
                    add(null, dotted(whole() / l))
                }
                'N' -> {
                    val n = number() ?: 0
                    add(if (n in 1..84) n - 1 else null, dotted(whole() / length))
                }
                'T' -> number()?.let { tempo = it.coerceIn(32, 255) }
                'O' -> number()?.let { octave = it.coerceIn(0, 6) }
                'L' -> number()?.let { length = it.coerceIn(1, 64) }
                'V' -> number()
                '<' -> octave = (octave - 1).coerceAtLeast(0)
                '>' -> octave = (octave + 1).coerceAtMost(6)
                'M' -> when (s.getOrNull(i++)) {
                    'N' -> sounding = 7.0 / 8
                    'L' -> sounding = 1.0
                    'S' -> sounding = 3.0 / 4
                }
            }
        }
        return Tune(notes)
    }

    private companion object {
        /** Semitones above C for A, B, C, D, E, F, G. */
        val STEPS = intArrayOf(9, 11, 0, 2, 4, 5, 7)
        const val A_OF_OCTAVE_3 = 45
    }
}

/**
 * Says, one character at a time, whether what follows a music introducer can still be a music string. It is strict on
 * purpose: ESC [ M is also "delete line", and ordinary words after it must be refused early.
 */
class MusicGrammar(private val implicitM: Boolean) {
    private enum class At { START, FIRST_N, ITEM, NOTE, NUMBER, DOT, MODE, ARGUMENT }

    private var at = At.START

    fun accepts(input: Char): Boolean {
        if (input == ' ') return true
        val c = if (input in 'a'..'z') input - 32 else input
        if (at == At.START && implicitM) {
            if (c in "BFLS") return to(At.ITEM)
            if (c == 'N') return to(At.FIRST_N)
        }
        if (at == At.FIRST_N) {
            if (c in '0'..'9') return to(At.NUMBER)
            at = At.ITEM // it was MN
        }
        if (at == At.ARGUMENT) return c in '0'..'9' && to(At.NUMBER)
        if (at == At.MODE) return c in "FBNLS" && to(At.ITEM)
        return when (c) {
            in 'A'..'G', 'P', 'R' -> to(At.NOTE)
            'T', 'O', 'L', 'N', 'V' -> to(At.ARGUMENT)
            'M' -> to(At.MODE)
            '<', '>' -> to(At.ITEM)
            '#', '+', '-' -> at == At.NOTE
            in '0'..'9' -> (at == At.NOTE || at == At.NUMBER) && to(At.NUMBER)
            '.' -> (at == At.NOTE || at == At.NUMBER || at == At.DOT) && to(At.DOT)
            else -> false
        }
    }

    private fun to(next: At): Boolean {
        at = next
        return true
    }
}
