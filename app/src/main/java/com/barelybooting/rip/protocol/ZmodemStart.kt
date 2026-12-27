package com.barelybooting.rip.protocol

import java.io.ByteArrayOutputStream

/**
 * Finds the start of a ZMODEM transfer in the terminal stream (#9). A start is one whole hex header: ZRQINIT (the
 * board wants to send) or ZRINIT (the board is ready to receive), with a matching CRC. Anything less is ordinary
 * text and is passed on byte for byte, in order.
 *
 * Asterisks are common in ordinary output (password echo, borders), so they are never held past the end of a read;
 * only a header already begun with ZDLE is held, and [finish] releases it if the stream ends there.
 */
internal class ZmodemStart(
    private val text: (ByteArray) -> Unit,
    private val found: (type: Int, arg: Long) -> Unit,
) {
    private val out = ByteArrayOutputStream()

    /** Pads in a row just before this byte (at most 2), and how many of them have not been passed on yet. */
    private var pads = 0
    private var heldPads = 0
    private var inHeader = false
    private val body = ByteArrayOutputStream(16)
    private var trailer = TRAILER_DONE

    fun accept(bytes: ByteArray, from: Int = 0) {
        for (i in from until bytes.size) step(bytes[i].toInt() and 255)
        if (!inHeader) releasePads()
        flushText()
    }

    /** The stream ended: whatever was held was not a transfer. */
    fun finish() {
        if (inHeader) release() else releasePads()
        flushText()
    }

    private fun step(b: Int) {
        if (trailer < TRAILER_DONE) {
            // CR, LF (some set its high bit), XON after the header: each at most once, in order.
            val at = when (b) { 13 -> 0; 10, 0x8a -> 1; Zmodem.XON -> 2; else -> -1 }
            if (at >= trailer) {
                trailer = at + 1
                return
            }
            trailer = TRAILER_DONE
        }
        if (inHeader) {
            if (fits(b)) {
                body.write(b)
                if (body.size() == BODY_LENGTH) complete()
                return
            }
            release()
        }
        when {
            b == Zmodem.PAD -> {
                if (heldPads == 2) out.write(b) else heldPads++
                pads = minOf(2, pads + 1)
            }
            b == Zmodem.ZDLE && pads == 2 -> {
                inHeader = true
                body.reset()
            }
            else -> {
                releasePads()
                pads = 0
                out.write(b)
            }
        }
    }

    /** B, then type 00 or 01, then four argument bytes and the CRC, all in hex. */
    private fun fits(b: Int): Boolean = when (body.size()) {
        0 -> b == Zmodem.HEX
        1 -> b == 0x30
        2 -> b == 0x30 || b == 0x31
        else -> Zmodem.hexValue(b) >= 0
    }

    private fun complete() {
        val s = body.toByteArray()
        val raw = IntArray(7) { Zmodem.hexValue(s[1 + 2 * it].toInt()) shl 4 or Zmodem.hexValue(s[2 + 2 * it].toInt()) }
        val crc = (0..4).fold(0) { c, i -> Zmodem.crc16(c, raw[i]) }
        if (crc != (raw[5] shl 8 or raw[6])) {
            release()
            return
        }
        inHeader = false
        pads = 0
        heldPads = 0
        trailer = 0
        flushText()
        found(raw[0], (4 downTo 1).fold(0L) { a, i -> a shl 8 or raw[i].toLong() })
    }

    private fun release() {
        inHeader = false
        releasePads()
        pads = 0
        out.write(Zmodem.ZDLE)
        body.writeTo(out)
    }

    private fun releasePads() {
        repeat(heldPads) { out.write(Zmodem.PAD) }
        heldPads = 0
    }

    private fun flushText() {
        if (out.size() == 0) return
        val b = out.toByteArray()
        out.reset()
        text(b)
    }

    private companion object {
        const val BODY_LENGTH = 15
        const val TRAILER_DONE = 3
    }
}
