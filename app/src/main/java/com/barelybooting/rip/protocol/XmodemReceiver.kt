package com.barelybooting.rip.protocol

import java.io.IOException

/**
 * The receiving side of XMODEM and, with [batch], YMODEM. The receiver leads: it asks for the first block again and
 * again, first for CRC blocks ("C") and, in XMODEM, then for checksum blocks (NAK).
 *
 * Everything between the asking and the last answer is checked: the block number and its complement, the CRC or
 * checksum, the order. A block that is not the expected one or a repeat of the last ends the transfer, because bytes
 * are missing then and nothing can bring them back.
 *
 * The blocks are raw, so a Telnet board that treats CR, NUL or 0xff its own way damages the same block every time.
 * [lineTrouble] is called before each new request for a damaged block, so the caller can read the line another way.
 */
internal class XmodemReceiver(
    private val send: (ByteArray) -> Unit,
    private val host: ReceiveHost,
    private val batch: Boolean,
    private val maxSize: Long,
    private val lineTrouble: () -> Unit = {},
) : ReceiveEngine {
    /** START: asking for the first block, or in a batch for the next file's header. */
    private enum class State { START, DECIDE, DATA, OVER }
    private enum class Part { LEAD, NUMBER, COMPLEMENT, BODY, CHECK, PURGE }

    private var state = State.START
    private var part = Part.LEAD
    private var crc = true
    private var number = 0
    private var complement = 0
    private var size = 0
    private var have = 0
    private var check = 0
    private var checkBytes = 0
    private val buf = ByteArray(Xmodem.LARGE)
    private var header = ByteArray(0)

    private var expected = 1
    private var firstBlock = true
    private var declared: Long? = null
    private var files = 0
    private var eotSeen = false
    private var cans = 0
    private var asks = 0
    private var errors = 0
    private var retries = 0
    private var now = 0L
    private var lastByte = 0L
    private var lastStep = 0L
    private var blockSince = 0L
    private var purgeSince = 0L
    private var decideSince = 0L

    override var received = 0L
        private set

    /** How many filler characters end the current file. They may be filler or may be the file's own: only the size tells. */
    var filler = 0
        private set
    val over: Boolean get() = state == State.OVER

    override fun start(now: Long) {
        this.now = now
        ask()
    }

    private fun byte(b: Int) = send(byteArrayOf(b.toByte()))

    /** Asks for the first block: CRC four times, then in XMODEM checksum four times, and so on. */
    private fun ask() {
        crc = batch || asks % 8 < 4
        asks++
        lastStep = now
        byte(if (crc) Xmodem.CRC else Xmodem.NAK)
    }

    override fun accept(bytes: ByteArray, from: Int, now: Long): Int {
        this.now = now
        lastByte = now
        var i = from
        while (i < bytes.size && state != State.OVER) {
            val b = bytes[i].toInt() and 255
            // After a finished file a board may go back to its menu without closing the batch. That text is not ours.
            if (state == State.START && files > 0 && part == Part.LEAD && b !in LEADS) {
                finish()
                return i
            }
            step(b)
            i++
        }
        return i
    }

    private fun step(b: Int) {
        when (part) {
            Part.LEAD -> lead(b)
            Part.NUMBER -> { number = b; part = Part.COMPLEMENT }
            Part.COMPLEMENT -> { complement = b; part = Part.BODY }
            Part.BODY -> {
                buf[have++] = b.toByte()
                if (have == size) { part = Part.CHECK; check = 0; checkBytes = 0 }
            }
            Part.CHECK -> {
                check = check shl 8 or b
                if (++checkBytes == (if (crc) 2 else 1)) block()
            }
            Part.PURGE -> cans = if (b == Xmodem.CAN) cans + 1 else 0
        }
    }

    private fun lead(b: Int) {
        if (b == Xmodem.CAN) {
            if (++cans == Xmodem.CANCEL_RUN) fail(TransferFault.CANCELLED_BY_BOARD)
            return
        }
        cans = 0
        when (b) {
            Xmodem.SOH, Xmodem.STX -> {
                size = if (b == Xmodem.SOH) Xmodem.SMALL else Xmodem.LARGE
                have = 0
                blockSince = now
                part = Part.NUMBER
            }
            Xmodem.EOT -> endOfFile()
        }
    }

    private fun block() {
        part = Part.LEAD
        if (number + complement != 255 || check != Xmodem.check(buf, size, crc)) return damaged()
        when (state) {
            State.START -> when {
                batch && number == 0 -> fileInfo()
                !batch && number == 1 -> {
                    state = State.DATA
                    host.begun()
                    data()
                }
                // The other protocol's first block: going on would store a header as data, or data without a name.
                number <= 1 -> fail(TransferFault.WRONG_PROTOCOL)
                else -> damaged()
            }
            // The header again, because nobody has answered yet. Another one would swap the file under the dialog.
            State.DECIDE -> if (number != 0 || !buf.copyOf(size).contentEquals(header)) fail(TransferFault.PROTOCOL)
            State.DATA -> when (number) {
                expected -> data()
                (expected - 1) and 255 -> repeated()
                else -> fail(TransferFault.PROTOCOL)
            }
            State.OVER -> {}
        }
    }

    private fun fileInfo() {
        header = buf.copyOf(size)
        val f = ZmodemReceiver.parse(header)
        if (f.rawName.isEmpty()) {
            byte(Xmodem.ACK)
            return finish()
        }
        declared = f.size
        state = State.DECIDE
        decideSince = now
        errors = 0
        host.offered(f)
    }

    override fun acceptFile(now: Long) {
        if (state != State.DECIDE) return
        this.now = now
        state = State.DATA
        expected = 1
        firstBlock = true
        eotSeen = false
        received = 0
        filler = 0
        errors = 0
        retries = 0
        lastStep = now
        send(byteArrayOf(Xmodem.ACK.toByte(), Xmodem.CRC.toByte()))
    }

    /** YMODEM has no way to pass over one file, so the whole batch would have to stop: the dialog does not offer it. */
    override fun skipFile(now: Long) {}

    private fun data() {
        var n = size
        val want = declared
        if (want != null) {
            // The header gives the size, so what fills up the last block is known and left out.
            n = minOf(size.toLong(), want - received).toInt()
            if (n == 0) return fail(TransferFault.SIZE_MISMATCH)
        }
        if (received + n > maxSize) return fail(TransferFault.TOO_LARGE)
        try {
            host.write(buf, n)
        } catch (e: IOException) {
            return fail(TransferFault.STORAGE)
        }
        received += n
        filler = 0
        if (want == null) while (filler < n && buf[n - 1 - filler].toInt() == Xmodem.PAD) filler++
        expected = (expected + 1) and 255
        firstBlock = false
        eotSeen = false
        errors = 0
        retries = 0
        lastStep = now
        byte(Xmodem.ACK)
    }

    /** Our answer to this block got lost or was slow. It is stored already. */
    private fun repeated() {
        if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
        // A repeated header is left alone: an answer now could be taken as one for the first data block.
        if (!firstBlock) byte(Xmodem.ACK)
    }

    private fun endOfFile() {
        when (state) {
            // Between files the board repeats EOT only when it missed the answer.
            State.START -> if (files > 0) {
                if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
                byte(Xmodem.ACK)
            } else if (!batch) {
                state = State.DATA
                host.begun()
                endOfFile()
            }
            State.DATA -> {
                val want = declared
                if (!eotSeen && want != received) {
                    // One damaged byte can look like the end of the file, so an unexpected one has to be said twice.
                    eotSeen = true
                    lastStep = now
                    return byte(Xmodem.NAK)
                }
                if (want != null && want != received) return fail(TransferFault.SIZE_MISMATCH)
                if (!host.fileDone()) return fail(TransferFault.STORAGE)
                files++
                byte(Xmodem.ACK)
                if (!batch) return finish()
                state = State.START
                asks = 0
                errors = 0
                ask()
            }
            State.DECIDE, State.OVER -> {}
        }
    }

    /** Throws away the rest of what is on its way; [tick] asks again once the line is quiet. */
    private fun damaged() {
        part = Part.PURGE
        purgeSince = now
        cans = 0
    }

    private fun askAgain() {
        part = Part.LEAD
        if (cans >= Xmodem.CANCEL_RUN) return fail(TransferFault.CANCELLED_BY_BOARD)
        if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
        if (state == State.DECIDE) return
        lineTrouble()
        request()
    }

    private fun request() {
        lastStep = now
        when {
            // A damaged block is still an answer to the last way of asking, so that one is kept.
            (state == State.START || firstBlock) && crc -> byte(Xmodem.CRC)
            else -> byte(Xmodem.NAK)
        }
    }

    override fun tick(now: Long) {
        this.now = now
        if (state == State.OVER) return
        if (part == Part.PURGE) {
            if (now - lastByte >= QUIET_MS || now - purgeSince >= PURGE_MS) askAgain()
            return
        }
        if (part != Part.LEAD) {
            // One byte now and then must not hold the session open.
            if (now - blockSince >= BLOCK_MS) return fail(TransferFault.NO_ANSWER)
            if (now - lastByte >= GAP_MS) {
                cans = 0
                askAgain()
            }
            return
        }
        when (state) {
            State.START -> if (now - lastStep >= ASK_MS) {
                when {
                    files > 0 && asks >= NEXT_FILE_ASKS -> finish()
                    asks >= MAX_ASKS -> fail(TransferFault.NO_ANSWER)
                    else -> ask()
                }
            }
            State.DECIDE -> if (now - decideSince >= ZmodemReceiver.DECIDE_MS) fail(TransferFault.NO_ANSWER)
            State.DATA -> if (now - lastStep >= RETRY_MS) {
                if (++retries > MAX_RETRIES) fail(TransferFault.NO_ANSWER) else request()
            }
            State.OVER -> {}
        }
    }

    private fun finish() {
        state = State.OVER
        host.sessionDone()
    }

    private fun fail(fault: TransferFault) {
        if (state == State.OVER) return
        state = State.OVER
        host.failed(fault)
    }

    companion object {
        const val ASK_MS = 3_000L
        const val MAX_ASKS = 20
        /** Asks for another file before taking the batch as finished: every ask is a "C" the board's menu might read. */
        const val NEXT_FILE_ASKS = 3
        const val RETRY_MS = 10_000L
        const val MAX_RETRIES = 6
        /** In a row, without one good new block in between. */
        const val MAX_ERRORS = 10
        const val GAP_MS = 3_000L
        const val BLOCK_MS = 60_000L
        const val QUIET_MS = 300L
        const val PURGE_MS = 10_000L
        private val LEADS = setOf(Xmodem.SOH, Xmodem.STX, Xmodem.EOT, Xmodem.CAN)
    }
}
