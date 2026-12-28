package com.barelybooting.rip.rip2

import kotlin.random.Random

/** Streams for the tests that try to break the engine. */
internal object Rip2Fuzz {
    /** Every command letter, with a number of digits that is right for it now and then. */
    private val HEADS = listOf(
        "h", "!", "(", ")", "J", "n", "f", "v", "E", "*", "w", "b", "e", "H", ">", "g", "c", "k", "Q", "a", "D", "d", "M", "W",
        "X", "L", "l", "P", "p", "=", "C", "O", "V", "i", "A", "I", "Z", "z", "t", "x", "R", "K", "B", "U", "u", "G", "o", "S", "s", "N",
        "F", "m", "T", "@", "Y", "y",
        "1T", "1t", "1E", "1C", "1P", "1W", "1I", "1b", "1g", "1G", "1p", "1i", "1M", "1K", "1k", "1c", "1B", "1U", "1w", "1\u001b", "1D", "1R", "1F",
        "2P", "2s", "2p", "2C", "2W", "2A", "2T", "2Y", "2B", "2E", "2R", "3D", "3e", "9\u001b", "9U",
    )
    private val EXTRA_HEADS = listOf("28", "29", "&", "-", "]", "[", "+", "_", "<", "<02", "<0304", "^", "~", "j")
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#&"

    fun command(r: Random, extras: Boolean = false): String {
        val heads = if (extras && r.nextBoolean()) EXTRA_HEADS else HEADS
        val s = StringBuilder(heads[r.nextInt(heads.size)])
        val high = if (r.nextInt(4) == 0) 64 else 36
        val zeros = r.nextInt(3)
        repeat(r.nextInt(if (r.nextInt(20) == 0) 600 else 45)) { s.append(if (r.nextInt(3) < zeros) '0' else DIGITS[r.nextInt(high)]) }
        if (r.nextInt(6) == 0) s.append("<>L\$RIPVER\$ab<>^m((x::y))\$").append(r.nextInt())
        return s.toString()
    }

    fun stream(r: Random, commands: Int, extras: Boolean = false): ByteArray {
        val s = StringBuilder()
        while (s.length < commands * 25) {
            s.append("!|")
            repeat(r.nextInt(1, 8)) { s.append(command(r, extras)).append('|') }
            s.append(if (r.nextInt(5) == 0) "\\\r\n" else "\r\n")
        }
        val b = s.toString().toByteArray(Charsets.ISO_8859_1)
        // Some streams are damaged on the way.
        if (r.nextInt(3) == 0) repeat(b.size / 100 + 1) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }
        return b
    }

    /** A picture of our own that uses most kinds of command. */
    fun scene(): String = buildString {
        append("!|*|S010C|K").append(megas(10, 10, 200, 100)).append("|c0E|=00000003|C").append(megas(300, 100, 60))
        append("|S0A0B|o").append(megas(450, 100, 80, 40)).append("|=01000001|R").append(megas(5, 120, 630, 300)).append("\r\n")
        append("Some text\r\n!|Y01000400|@").append(megas(30, 140)).append("Barely \\| Booting\\\r\n!|Y00000200|c0A|TMore")
        append("|1C").append(megas(20, 20, 90, 60)).append("0|1P").append(megas(400, 200)).append("000")
        append("|F").append(megas(300, 100)).append("0E|p05").append(megas(100, 200, 200, 200, 120, 290, 150, 170, 180, 290)).append("\r\n")
    }
}
