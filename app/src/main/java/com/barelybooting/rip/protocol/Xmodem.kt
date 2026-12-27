package com.barelybooting.rip.protocol

/**
 * XMODEM and YMODEM framing: constants and the two block checks. Written from the public protocol description (Chuck
 * Forsberg, "XMODEM/YMODEM Protocol Reference", 1988). Both protocols send raw, unescaped blocks and wait for an
 * answer to each, so they are slow and need a line that changes no byte; see [XmodemReceiver] for what happens on one
 * that does. YMODEM-g (no answers) is not supported.
 */
internal object Xmodem {
    const val SOH = 1       // a block of 128 bytes follows
    const val STX = 2       // a block of 1024 bytes follows
    const val EOT = 4
    const val ACK = 6
    const val NAK = 0x15
    const val CAN = 0x18
    const val CRC = 0x43    // "C": the receiver wants CRC-16

    /** Fills the last block. Nothing in XMODEM says how much of a block is filler. */
    const val PAD = 0x1a
    const val SMALL = 128
    const val LARGE = 1024

    /** CANs in a row that cancel. One alone may be line noise. */
    const val CANCEL_RUN = 2

    fun check(data: ByteArray, len: Int, crc: Boolean): Int {
        var c = 0
        for (i in 0 until len) c = if (crc) Zmodem.crc16(c, data[i].toInt()) else (c + (data[i].toInt() and 255)) and 255
        return c
    }

    /** One whole block of [size] bytes, filled up with [fill]. */
    fun block(number: Int, data: ByteArray, len: Int, size: Int, crc: Boolean, fill: Int = PAD): ByteArray {
        val body = ByteArray(size) { if (it < len) data[it] else fill.toByte() }
        val c = check(body, size, crc)
        val head = byteArrayOf((if (size == LARGE) STX else SOH).toByte(), number.toByte(), (number xor 255).toByte())
        return head + body + if (crc) byteArrayOf((c shr 8).toByte(), c.toByte()) else byteArrayOf(c.toByte())
    }
}
