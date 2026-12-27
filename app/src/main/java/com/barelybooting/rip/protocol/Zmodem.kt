package com.barelybooting.rip.protocol

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * ZMODEM framing (#9): constants, headers, escaping and the incremental byte parser that both directions share.
 * Written from the public protocol description (Chuck Forsberg, "The ZMODEM Inter Application File Transfer
 * Protocol", 1988). No Android imports, no I/O and no blocking: bytes in, events out.
 */
internal object Zmodem {
    const val PAD = 0x2a
    const val ZDLE = 0x18
    const val XON = 0x11
    const val XOFF = 0x13

    // Header encodings
    const val BIN16 = 0x41
    const val HEX = 0x42
    const val BIN32 = 0x43

    // Frame types
    const val ZRQINIT = 0
    const val ZRINIT = 1
    const val ZSINIT = 2
    const val ZACK = 3
    const val ZFILE = 4
    const val ZSKIP = 5
    const val ZNAK = 6
    const val ZABORT = 7
    const val ZFIN = 8
    const val ZRPOS = 9
    const val ZDATA = 10
    const val ZEOF = 11
    const val ZFERR = 12
    const val ZCRC = 13
    const val ZCHALLENGE = 14
    const val ZCAN = 16
    const val ZFREECNT = 17
    const val ZCOMMAND = 18

    // How a data subpacket ends
    const val END_FRAME = 0x68      // ZCRCE: the frame ends, a header follows
    const val END_MORE = 0x69       // ZCRCG: more data follows, no answer wanted
    const val END_ACK = 0x6a        // ZCRCQ: more data follows, answer with ZACK
    const val END_WAIT = 0x6b       // ZCRCW: the frame ends and the sender waits for ZACK
    const val RUB0 = 0x6c           // ZDLE l is 0x7f
    const val RUB1 = 0x6d           // ZDLE m is 0xff

    // Receiver capabilities (ZF0 of ZRINIT)
    const val CANFDX = 0x01
    const val CANOVIO = 0x02
    const val CANFC32 = 0x20
    const val ESCCTL = 0x40

    /** Largest data subpacket taken. The specification says 1024; common senders go up to 8192. */
    const val MAX_SUBPACKET = 8192

    /** CANs in a row that cancel a session. */
    const val CANCEL_RUN = 5

    /** The cancel string: eight CAN, then backspaces that wipe them from a command line that echoed them. */
    val CANCEL: ByteArray get() = ByteArray(18) { if (it < 8) ZDLE.toByte() else 8 }

    fun crc16(crc: Int, b: Int): Int {
        var c = crc xor ((b and 255) shl 8)
        repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1 }
        return c and 0xffff
    }

    /** A hex header, the form used for everything that is not followed by data. Ends in a plain CR LF pair, which Telnet leaves alone. */
    fun hexHeader(type: Int, arg: Long = 0): ByteArray {
        val raw = headerBytes(type, arg)
        val crc = raw.fold(0) { c, b -> crc16(c, b.toInt()) }
        val out = ByteArrayOutputStream(24)
        out.write(PAD); out.write(PAD); out.write(ZDLE); out.write(HEX)
        for (b in raw.map { it.toInt() and 255 } + listOf(crc shr 8, crc and 255)) {
            out.write(DIGITS[b shr 4].code)
            out.write(DIGITS[b and 15].code)
        }
        out.write(13); out.write(10)
        if (type != ZACK && type != ZFIN) out.write(XON)
        return out.toByteArray()
    }

    /** A binary header, used before data. CRC-32 only when the receiver offered it. */
    fun binHeader(out: ByteArrayOutputStream, type: Int, arg: Long, crc32: Boolean) {
        out.write(PAD); out.write(ZDLE); out.write(if (crc32) BIN32 else BIN16)
        val raw = headerBytes(type, arg)
        for (b in raw) escape(out, b.toInt())
        writeCrc(out, raw, raw.size, -1, crc32)
    }

    fun subpacket(out: ByteArrayOutputStream, data: ByteArray, len: Int, end: Int, crc32: Boolean) {
        for (i in 0 until len) escape(out, data[i].toInt())
        out.write(ZDLE); out.write(end)
        writeCrc(out, data, len, end, crc32)
    }

    private fun writeCrc(out: ByteArrayOutputStream, data: ByteArray, len: Int, end: Int, crc32: Boolean) {
        if (crc32) {
            val c = CRC32().apply { update(data, 0, len); if (end >= 0) update(end) }.value
            for (s in 0..24 step 8) escape(out, (c shr s).toInt())
        } else {
            var c = 0
            for (i in 0 until len) c = crc16(c, data[i].toInt())
            if (end >= 0) c = crc16(c, end)
            escape(out, c shr 8)
            escape(out, c)
        }
    }

    /**
     * Escapes every control character (0-31, 128-159), 0x7f and 0xff. The protocol only asks for a few, but this way
     * the stream holds no bare CR, no NUL and no 0xff, so nothing in it can be changed by Telnet: no CR NUL
     * stuffing on a board that never agreed to binary, and no doubled 0xff on a board that does not undo it.
     */
    fun escape(out: ByteArrayOutputStream, value: Int) {
        val b = value and 255
        when {
            b == 0xff -> { out.write(ZDLE); out.write(RUB1) }
            b == 0x7f -> { out.write(ZDLE); out.write(RUB0) }
            b and 0x60 == 0 -> { out.write(ZDLE); out.write(b xor 0x40) }
            else -> out.write(b)
        }
    }

    /** Type, then the 32-bit argument low byte first (a position; for flags, ZF0 is the last byte). */
    fun headerBytes(type: Int, arg: Long): ByteArray =
        byteArrayOf(type.toByte(), arg.toByte(), (arg shr 8).toByte(), (arg shr 16).toByte(), (arg shr 24).toByte())

    fun hexValue(b: Int): Int = when (b) {
        in 0x30..0x39 -> b - 0x30
        in 0x61..0x66 -> b - 0x61 + 10
        in 0x41..0x46 -> b - 0x41 + 10
        else -> -1
    }

    private const val DIGITS = "0123456789abcdef"
}

/**
 * Turns received bytes into headers and data subpackets, one byte at a time, so any split of the stream gives the
 * same events. Every buffer is fixed: a subpacket past [Zmodem.MAX_SUBPACKET] is an error, not a bigger buffer.
 */
internal class ZmodemParser(private val events: Events) {
    interface Events {
        /** A header with a good CRC. Call [expectData] from here when data follows it. */
        fun header(type: Int, arg: Long)
        fun badHeader()

        /** A data subpacket with a good CRC. [buf] is reused after the call. */
        fun data(buf: ByteArray, len: Int, end: Int)
        fun badData()
        fun cancelled()
    }

    private enum class State { HUNT, PAD, KIND, HEX, BIN, DATA, DATA_CRC }

    private var state = State.HUNT
    private var cans = 0
    private var escaped = false
    private var wide = false
    private var hexHeader = false
    private var skipLineEnd = false
    private val head = ByteArray(9)
    private var have = 0
    private var nibble = -1
    private val buf = ByteArray(Zmodem.MAX_SUBPACKET)
    private var len = 0
    private var end = 0

    /** Data subpackets follow the header just reported. */
    fun expectData() {
        state = State.DATA
        len = 0
        escaped = false
        skipLineEnd = hexHeader
    }

    fun accept(input: Int) {
        val b = input and 255
        if (b == Zmodem.ZDLE) {
            if (++cans == Zmodem.CANCEL_RUN) {
                state = State.HUNT
                events.cancelled()
                return
            }
        } else {
            cans = 0
        }
        when (state) {
            State.HUNT -> if (b == Zmodem.PAD) state = State.PAD
            State.PAD -> state = when (b) {
                Zmodem.PAD -> State.PAD
                Zmodem.ZDLE -> State.KIND
                else -> State.HUNT
            }
            State.KIND -> {
                have = 0
                nibble = -1
                escaped = false
                hexHeader = b == Zmodem.HEX
                wide = b == Zmodem.BIN32
                state = when (b) {
                    Zmodem.HEX -> State.HEX
                    Zmodem.BIN16, Zmodem.BIN32 -> State.BIN
                    Zmodem.PAD -> State.PAD
                    else -> State.HUNT
                }
            }
            State.HEX -> hexByte(b)
            State.BIN -> {
                val v = decode(b)
                if (v == SKIP) return
                if (v >= 256) return badHeader()
                headByte(v, if (wide) 9 else 7)
            }
            State.DATA -> dataByte(b)
            State.DATA_CRC -> {
                val v = decode(b)
                if (v == SKIP) return
                if (v >= 256) return badData()
                head[have++] = v.toByte()
                if (have == (if (wide) 4 else 2)) endData()
            }
        }
    }

    private fun hexByte(b: Int) {
        val v = Zmodem.hexValue(b)
        if (v < 0) return badHeader()
        if (nibble < 0) {
            nibble = v
        } else {
            val whole = nibble shl 4 or v
            nibble = -1
            headByte(whole, 7)
        }
    }

    private fun headByte(v: Int, size: Int) {
        head[have++] = v.toByte()
        if (have < size) return
        if (!crcMatches(head, 5, -1, head, 5)) return badHeader()
        state = State.HUNT
        var arg = 0L
        for (i in 4 downTo 1) arg = arg shl 8 or (head[i].toLong() and 255)
        events.header(head[0].toInt() and 255, arg)
    }

    private fun dataByte(b: Int) {
        if (skipLineEnd) {
            // A hex header ends in CR LF (some send the LF with its high bit set) before its data starts.
            if (b == 13 || b == 10 || b == 0x8a) return
            if (b != Zmodem.XON) skipLineEnd = false
        }
        val v = decode(b)
        when {
            v == SKIP -> return
            v >= END -> {
                end = v - END
                have = 0
                state = State.DATA_CRC
            }
            v >= 256 || len == buf.size -> badData()
            else -> buf[len++] = v.toByte()
        }
    }

    private fun endData() {
        if (!crcMatches(buf, len, end, head, 0)) return badData()
        val n = len
        len = 0
        state = if (end == Zmodem.END_MORE || end == Zmodem.END_ACK) State.DATA else State.HUNT
        events.data(buf, n, end)
    }

    private fun crcMatches(data: ByteArray, len: Int, end: Int, crc: ByteArray, at: Int): Boolean {
        if (wide) {
            val c = CRC32().apply { update(data, 0, len); if (end >= 0) update(end) }.value
            return (0..3).all { crc[at + it] == (c shr (8 * it)).toByte() }
        }
        var c = 0
        for (i in 0 until len) c = Zmodem.crc16(c, data[i].toInt())
        if (end >= 0) c = Zmodem.crc16(c, end)
        return crc[at] == (c shr 8).toByte() && crc[at + 1] == c.toByte()
    }

    /** Undoes one step of ZDLE escaping: a byte value, [SKIP], [END] plus a subpacket end, or [BAD]. */
    private fun decode(b: Int): Int {
        if (b == Zmodem.ZDLE) {
            escaped = true
            return SKIP
        }
        // Flow control the line added; a real one is always escaped.
        if (b and 0x7f == Zmodem.XON || b and 0x7f == Zmodem.XOFF) return SKIP
        if (!escaped) return b
        escaped = false
        return when {
            b in Zmodem.END_FRAME..Zmodem.END_WAIT -> END + b
            b == Zmodem.RUB0 -> 0x7f
            b == Zmodem.RUB1 -> 0xff
            b and 0x60 == 0x40 -> b xor 0x40
            else -> BAD
        }
    }

    private fun badHeader() {
        state = State.HUNT
        events.badHeader()
    }

    private fun badData() {
        state = State.HUNT
        events.badData()
    }

    private companion object {
        const val SKIP = -1
        const val BAD = 256
        const val END = 1000
    }
}

/**
 * Swallows what still belongs to the protocol after the last frame, and nothing more: the line end of the closing
 * header and, for a download, the sender's "OO" sign-off. The first byte that does not fit is the board's own text.
 */
internal class ZmodemTail(signOff: Boolean) {
    private val steps = listOf(setOf(13), setOf(10, 0x8a), setOf(Zmodem.XON)) +
        if (signOff) listOf(setOf(OH), setOf(OH)) else emptyList()
    private var step = 0

    /** Set when the tail is complete; any [leftover] belongs to the terminal. */
    var done = false
        private set
    var leftover = ByteArray(0)
        private set

    /** True when [b] was swallowed. */
    fun accept(b: Int): Boolean {
        if (done) return false
        for (i in step until steps.size) {
            // The first O is required before the second: an "O" that starts the board's own text is given back.
            if (i == LAST_OH && step < LAST_OH) break
            if (b and 255 in steps[i]) {
                step = i + 1
                if (step == steps.size) done = true
                return true
            }
        }
        stop()
        return false
    }

    fun stop() {
        if (!done && step == LAST_OH) leftover = byteArrayOf(OH.toByte())
        done = true
    }

    private companion object {
        const val OH = 0x4f
        const val LAST_OH = 4
    }
}
