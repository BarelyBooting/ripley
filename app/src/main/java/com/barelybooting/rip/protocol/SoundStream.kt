package com.barelybooting.rip.protocol

/**
 * Sits between [RipMux] and the ANSI grid and listens for sound. Every byte reaches [out] in order and unchanged,
 * except a complete ANSI music string, which is played and not shown. It writes nothing to the BBS.
 *
 * Music is ESC [ M, ESC [ N or ESC [ | (no parameters), a PLAY string, then SO (0x0E) or RS (0x1E), the introducers
 * SyncTERM documents in its CTerm specification; after ESC [ M a leading B, F, L, S, or N without a digit, means MB,
 * MF, ML, MS or MN, also as SyncTERM does. Unlike SyncTERM no setting is needed to tell ESC [ M from "delete line":
 * it is music only when a whole valid string and its end byte follow. Anything else is handed to the grid as it came,
 * at the first byte that does not fit, after [SoundLimits.MAX_STRING] bytes, or on [release].
 */
class SoundStream(
    private val out: (Int) -> Unit,
    private val bell: () -> Unit,
    private val tune: (Tune) -> Unit,
    /** As the grid's: a Sixel picture also ends at CAN, SUB or another escape sequence. */
    private val sixel: Boolean = false,
) {
    private enum class State { GROUND, ESC, CSI, MUSIC }

    private var state = State.GROUND
    private val body = StringBuilder()
    private var introducer = 0
    private var grammar = MusicGrammar(false)
    private val mml = Mml()

    /**
     * As [Ansi] reads an OSC, DCS, APC or PM string (1, or 2 after its ESC): the BEL that ends one is not a bell.
     * With [sixel], 3 is after ESC P and 4 is inside a picture.
     */
    private var string = 0
    private var numbers = 0 // characters between ESC P and the "q" of a picture

    /** True while bytes are held back. The owner calls [release] if nothing more arrives for a while. */
    val holding: Boolean get() = state != State.GROUND

    fun accept(input: Int) {
        val b = input and 255
        when (state) {
            State.GROUND -> ground(b)
            State.ESC -> when {
                b == '['.code -> state = State.CSI
                b == ']'.code || b == 'P'.code || b == '_'.code || b == '^'.code -> {
                    release()
                    string = if (sixel && b == 'P'.code) 3 else 1
                    numbers = 0
                    out(b)
                }
                b == 27 -> { // the grid takes ESC ESC as one finished sequence
                    release()
                    out(b)
                }
                else -> {
                    release()
                    ground(b)
                }
            }
            State.CSI -> if (b == 'M'.code || b == 'N'.code || b == '|'.code) {
                state = State.MUSIC
                introducer = b
                grammar = MusicGrammar(b == 'M'.code)
                body.setLength(0)
            } else {
                release()
                ground(b)
            }
            State.MUSIC -> when {
                (b == 14 || b == 30) && body.isNotBlank() -> {
                    state = State.GROUND
                    tune(mml.play(body.toString(), introducer == 'M'.code))
                }
                body.length < SoundLimits.MAX_STRING && grammar.accepts(b.toChar()) -> body.append(b.toChar())
                else -> {
                    release()
                    ground(b)
                }
            }
        }
    }

    /** Hands held bytes to the grid, as they came. */
    fun release() {
        val held = state
        state = State.GROUND
        if (held == State.GROUND) return
        out(27)
        if (held == State.ESC) return
        out('['.code)
        if (held == State.CSI) return
        out(introducer)
        for (c in body) out(c.code)
    }

    private fun ground(b: Int) {
        if (string == 1) {
            if (b == 7) string = 0 else if (b == 27) string = 2
        } else if (string == 2) {
            string = if (b == 92) 0 else 1
        } else if (string == 3) {
            if (b == 27) {
                string = 2
            } else if (b == 'q'.code) {
                string = 4
            } else if ((b in 48..57 || b == ';'.code) && numbers < 32) {
                numbers++
            } else {
                string = 1
            }
        } else if (string == 4) {
            if (b == 24 || b == 26) {
                string = 0
            } else if (b == 27) {
                // Any sequence ends the picture, ESC \ too. The ESC is held like any other, so it goes on only once.
                string = 0
                state = State.ESC
                return
            }
        } else if (b == 27) {
            state = State.ESC
            return
        } else if (b == 7) {
            bell()
        }
        out(b)
    }
}
