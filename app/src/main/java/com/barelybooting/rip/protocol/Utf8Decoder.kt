package com.barelybooting.rip.protocol

/**
 * UTF-8 one byte at a time, so a character may be split across packets anywhere. A sequence that is cut short,
 * overlong, a surrogate or out of range gives U+FFFD, once per broken part, and the byte that broke it is then read
 * afresh: a control byte or ESC is never swallowed (the WHATWG and Unicode recommended rule; Utf8DecoderTest).
 */
class Utf8Decoder {
    private var need = 0
    private var cp = 0
    private var lo = 0x80
    private var hi = 0xBF

    fun feed(b: Int, out: (Int) -> Unit) {
        if (need > 0) {
            if (b in lo..hi) {
                cp = cp shl 6 or (b and 0x3F)
                lo = 0x80
                hi = 0xBF
                if (--need == 0) out(cp)
                return
            }
            need = 0
            out(REPLACEMENT)
        }
        lo = 0x80
        hi = 0xBF
        when (b) {
            in 0..0x7F -> out(b)
            in 0xC2..0xDF -> { need = 1; cp = b and 0x1F }
            in 0xE0..0xEF -> {
                need = 2
                cp = b and 0x0F
                if (b == 0xE0) lo = 0xA0 // overlong below
                if (b == 0xED) hi = 0x9F // surrogates above
            }
            in 0xF0..0xF4 -> {
                need = 3
                cp = b and 0x07
                if (b == 0xF0) lo = 0x90 // overlong below
                if (b == 0xF4) hi = 0x8F // past U+10FFFF above
            }
            else -> out(REPLACEMENT)
        }
    }

    companion object {
        const val REPLACEMENT = 0xFFFD
    }
}
