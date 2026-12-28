package com.barelybooting.rip.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Separates RIP lines and ESC[! probes from ANSI. Preserves packet boundaries and continued lines.
 * Port of the alpha's RipMux.java.
 */
class RipMux(
    private val version: String,
    private val ansi: (Int) -> Unit,
    private val rip: (ByteArray) -> Unit,
    private val reply: (ByteArray) -> Unit,
    /** RIPscrip 2.0 also starts a line at STX. Off for 1.54, where STX is a character like any other. */
    private val stx: Boolean = false,
) {
    private var pending = 0
    private var probe = 0

    /**
     * Inside a CSI sequence (after ESC [ that was not the RIP query). Its bytes go to the ANSI grid but print
     * nothing, so they leave [lineStart] as it was: a board may clear the line (CR ESC[K) or set colours before
     * a RIP line, and a RIP terminal still takes the "!" as the start of the line (RI-J, 2026-12-13).
     */
    private var csi = false
    private var inRip = false
    private var escaped = false
    private var continuedCr = false
    private var afterRipCr = false
    private var lineStart = true
    private val chunk = ByteArrayOutputStream()

    fun accept(input: Int) {
        val b = input and 255
        if (afterRipCr) {
            afterRipCr = false
            if (b == 10) return
        }
        if (inRip) {
            chunk.write(b)
            if (continuedCr) {
                continuedCr = false
                if (b == 10) {
                    escaped = false
                    return
                }
            }
            if (b == 13 || b == 10 || b == 12) {
                if (escaped) {
                    continuedCr = b == 13
                    escaped = false
                } else {
                    inRip = false
                    lineStart = true
                    afterRipCr = b == 13
                    flush()
                }
            } else if (b == 92) {
                escaped = !escaped
            } else {
                escaped = false
            }
            if (chunk.size() >= 4096) flush()
            return
        }
        if (csi) {
            if (b == 27 || b == 24 || b == 26) {
                csi = false // ESC, CAN, SUB end a sequence; handle the byte normally below
            } else {
                ansi(b)
                if (b in 0x40..0x7e) csi = false
                return
            }
        }
        if (probe == 1) {
            probe = 0
            if (b == 91) {
                probe = 2
                return
            }
            ansi(27)
        } else if (probe == 3) {
            // ESC [ 0 seen: "ESC[0!" is the 1.54 spec's other form of the query
            probe = 0
            if (b == 33) {
                if (version.isNotEmpty()) reply(version.toByteArray(StandardCharsets.US_ASCII))
                return
            }
            ansi(27)
            ansi(91)
            ansi(48)
            if (b == 27 || b == 24 || b == 26) {
                // fall through: handled as a fresh byte below
            } else {
                ansi(b)
                csi = b !in 0x40..0x7e
                return
            }
        } else if (probe == 2) {
            probe = 0
            if (b == 33) {
                if (version.isNotEmpty()) reply(version.toByteArray(StandardCharsets.US_ASCII))
                return
            }
            if (b == 48) {
                probe = 3
                return
            }
            ansi(27)
            ansi(91)
            if (b in 0x20..0x3f) {
                // a parameter or intermediate byte: the rest of the sequence follows
                ansi(b)
                csi = true
                return
            }
            if (b in 0x40..0x7e) {
                // final byte straight after ESC [ (ESC[K, ESC[H, ...): sequence done, nothing printed
                ansi(b)
                return
            }
        }
        if (pending != 0) {
            val old = pending
            pending = 0
            if (b == 124) {
                inRip = true
                chunk.write(old)
                chunk.write(b)
                return
            }
            ansi(old)
            lineStart = false
        }
        if (b == 27) {
            probe = 1
            return
        }
        if (version.isNotEmpty() && ((b == 33 && lineStart) || b == 1 || (stx && b == 2))) {
            pending = b
            return
        }
        ansi(b)
        lineStart = b == 13 || b == 10 || b == 12
    }

    fun flush() {
        if (chunk.size() > 0) {
            rip(chunk.toByteArray())
            chunk.reset()
        }
    }

    fun finish() {
        flush()
        if (pending != 0) ansi(pending)
        if (probe > 0) ansi(27)
        if (probe >= 2) ansi(91)
        if (probe == 3) ansi(48)
        pending = 0
        probe = 0
        csi = false
    }
}
