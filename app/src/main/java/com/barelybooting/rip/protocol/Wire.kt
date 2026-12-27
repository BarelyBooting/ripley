package com.barelybooting.rip.protocol

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Incremental Telnet framing. Negotiation and data writes share one lock.
 * Port of the alpha's Wire.java: binary, echo, SGA, TTYPE, NAWS. The window size told to the board is [cols] x [rows].
 */
class Wire(
    private val out: OutputStream,
    private val cols: Int = Ansi.W,
    private val rows: Int = Ansi.H,
    private val data: (Int) -> Unit,
) {
    private var state = 0
    private var command = 0
    private var option = 0
    private var cr = false
    private val local = BooleanArray(256)
    private val remote = BooleanArray(256)
    private val sub = ByteArrayOutputStream()

    /** The peer agreed to send binary (RFC 856): its CR arrives without an added NUL. */
    @Volatile var receivesBinary = false
        private set

    /**
     * TERMINAL is for the session: a CR NUL in what is typed is taken as already in Telnet form. The others are for the
     * bytes of a file (XMODEM and YMODEM, which cannot escape them), and set only while such a transfer runs. FILE is
     * the rule, with a NUL added after every CR, one that a NUL follows too; KEEP_NUL is for a board that adds none and
     * removes none; RAW is for a board that does not speak Telnet at all, so 0xff is a byte like any other.
     */
    enum class Framing { TERMINAL, FILE, KEEP_NUL, RAW }
    @Volatile var framing = Framing.TERMINAL
        set(value) {
            field = value
            if (value == Framing.KEEP_NUL || value == Framing.RAW) restart = true
        }

    /** After damage only: half a command read under the old framing must not swallow the first byte under the new one. */
    @Volatile private var restart = false

    /** One message, one write: the socket stream is unbuffered, so each write can be its own segment (#15). */
    private fun emit(bytes: ByteArray) {
        out.write(bytes)
        out.flush()
    }

    private fun raw(vararg b: Int) = emit(ByteArray(b.size) { b[it].toByte() })

    @Synchronized
    fun accept(input: Int) {
        val b = input and 255
        if (restart) {
            restart = false
            state = 0
            cr = false
        }
        when (state) {
            0 -> if (b == 255 && framing != Framing.RAW) state = 1 else deliver(b)
            1 -> when {
                b == 255 -> { deliver(b); state = 0 }
                b in 251..254 -> { command = b; state = 2 }
                b == 250 -> state = 3
                else -> state = 0
            }
            2 -> { negotiate(command, b); state = 0 }
            3 -> { option = b; sub.reset(); state = 4 }
            4 -> when {
                b == 255 -> state = 5
                sub.size() < 1024 -> sub.write(b)
                else -> state = 6
            }
            5 -> when {
                b == 240 -> {
                    if (option == 24 && local[24] && sub.size() == 1 && sub.toByteArray()[0].toInt() == 1) {
                        emit(
                            byteArrayOf(255.toByte(), 250.toByte(), 24, 0) +
                                "ANSI".toByteArray(StandardCharsets.US_ASCII) +
                                byteArrayOf(255.toByte(), 240.toByte()),
                        )
                    }
                    state = 0
                }
                b == 255 -> {
                    if (sub.size() < 1024) {
                        sub.write(255)
                        state = 4
                    } else {
                        state = 6
                    }
                }
                else -> state = 6
            }
            6 -> if (b == 255) state = 7
            7 -> state = if (b == 240) 0 else 6
            else -> state = 0
        }
    }

    private fun deliver(b: Int) {
        if (!remote[0] && cr && b == 0 && (framing == Framing.TERMINAL || framing == Framing.FILE)) {
            cr = false
            return
        }
        cr = !remote[0] && b == 13
        data(b)
    }

    private fun negotiate(cmd: Int, opt: Int) {
        when (cmd) {
            253 -> {
                val allow = opt == 0 || opt == 3 || opt == 24 || opt == 31
                if (!allow) {
                    raw(255, 252, opt)
                    return
                }
                if (!local[opt]) {
                    local[opt] = true
                    raw(255, 251, opt)
                    if (opt == 31) emit(windowSize())
                }
            }
            254 -> if (local[opt]) {
                local[opt] = false
                raw(255, 252, opt)
            }
            251 -> {
                val allow = opt == 0 || opt == 1 || opt == 3
                if (!allow) {
                    raw(255, 254, opt)
                    return
                }
                if (!remote[opt]) {
                    remote[opt] = true
                    if (opt == 0) receivesBinary = true
                    raw(255, 253, opt)
                }
            }
            252 -> if (remote[opt]) {
                remote[opt] = false
                if (opt == 0) receivesBinary = false
                raw(255, 254, opt)
            }
        }
    }

    /** RFC 1073: IAC SB NAWS, width and height as 16-bit values with a 255 byte doubled, IAC SE. */
    private fun windowSize(): ByteArray {
        val b = ByteArrayOutputStream()
        for (v in intArrayOf(255, 250, 31)) b.write(v)
        for (v in intArrayOf(cols shr 8 and 255, cols and 255, rows shr 8 and 255, rows and 255)) {
            b.write(v)
            if (v == 255) b.write(v)
        }
        b.write(255)
        b.write(240)
        return b.toByteArray()
    }

    @Synchronized
    fun send(bytes: ByteArray) {
        if (framing == Framing.RAW) return emit(bytes)
        val escaped = ByteArrayOutputStream(bytes.size + 8)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 255
            escaped.write(b)
            if (b == 255) escaped.write(255)
            if (b == 13 && !local[0] && framing != Framing.KEEP_NUL &&
                (i + 1 == bytes.size || (bytes[i + 1].toInt() != 10 && (bytes[i + 1].toInt() != 0 || framing == Framing.FILE)))
            ) {
                escaped.write(0)
            }
        }
        emit(escaped.toByteArray())
    }
}
