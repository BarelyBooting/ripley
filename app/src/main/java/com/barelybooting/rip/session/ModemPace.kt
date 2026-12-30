package com.barelybooting.rip.session

/**
 * Hands received bytes on at a modem's speed: a few at a time, ten bits to the byte, about thirty times a second.
 * Runs on the connection's reader thread, so while it waits the network waits too and nothing piles up here.
 */
class ModemPace(
    private val bps: Int,
    private val clock: () -> Long,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    private var nextAt = 0L

    /** [hurry]: the rest goes at once, for a file transfer. [live]: false once the session is over; the rest is dropped. */
    fun feed(b: ByteArray, live: () -> Boolean, hurry: () -> Boolean, out: (ByteArray) -> Unit) {
        if (bps <= 0) return out(b)
        val slice = maxOf(1, bps / 10 / SLICES)
        var at = 0
        while (at < b.size) {
            if (hurry()) return out(if (at == 0) b else b.copyOfRange(at, b.size))
            val wait = nextAt - clock()
            if (wait > 0) sleep(wait)
            if (!live()) return
            val n = minOf(slice, b.size - at)
            // A quiet line saves nothing up: the next screen starts at the modem's speed again.
            nextAt = maxOf(nextAt, clock()) + (n * 10_000L + bps - 1) / bps
            out(if (n == b.size) b else b.copyOfRange(at, at + n))
            at += n
        }
    }

    private companion object { const val SLICES = 30 }
}
