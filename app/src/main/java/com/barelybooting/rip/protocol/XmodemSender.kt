package com.barelybooting.rip.protocol

import java.io.IOException
import java.io.InputStream

/**
 * The sending side of XMODEM, XMODEM-1K and, with [batch], YMODEM. The board leads: it asks for CRC blocks ("C") or
 * checksum blocks (NAK), and every block waits for its answer, so there is never more than one on the line.
 *
 * [lineTrouble] is called before a refused block goes out again; see [XmodemReceiver].
 */
internal class XmodemSender(
    private val files: List<UploadFile>,
    private val batch: Boolean,
    private val large: Boolean,
    private val host: SendHost,
    private val maxSize: Long,
    private val lineTrouble: () -> Unit = {},
) : SendEngine {
    private enum class State { START, WAIT, OVER }

    /** What is on the line, or, in [State.START], what goes there once the board asks. */
    private enum class Kind { HEADER, DATA, END_OF_FILE, END_OF_BATCH }

    private var state = State.START
    private var kind = if (batch) Kind.HEADER else Kind.DATA
    private var current = 0
    private var crc = true
    private var number = 1
    private var packet = ByteArray(0)
    private var packetData = 0
    private var due = false
    private var stream: InputStream? = null
    private val buf = ByteArray(Xmodem.LARGE)
    private var bufFrom = 0
    private var bufTo = 0
    private var fileEnded = false
    private var begun = false
    private var cans = 0
    private var errors = 0
    private var retries = 0
    private var lastStep = 0L
    private var now = 0L

    override var confirmed = 0L
        private set
    override val startedAt = 0L

    /** Filler bytes at the end of the last file sent; the board cannot tell them from the file in XMODEM. */
    var filler = 0
        private set

    /** YMODEM tells the board every size, so it can cut the filler off. */
    val sendsSizes: Boolean get() = batch
    val over: Boolean get() = state == State.OVER

    fun start(now: Long) {
        this.now = now
        lastStep = now
    }

    override fun accept(bytes: ByteArray, from: Int, now: Long): Int {
        this.now = now
        // The board may still be printing its instructions, and "C" is an ordinary letter. Only a read that holds
        // nothing but requests starts the transfer; a board repeats its request, so none is missed for long.
        if (!begun && (from until bytes.size).any { bytes[it].toInt() != Xmodem.CRC && bytes[it].toInt() != Xmodem.NAK }) {
            for (i in from until bytes.size) if (state != State.OVER) cancelRun(bytes[i].toInt() and 255)
            return bytes.size
        }
        var i = from
        while (i < bytes.size && state != State.OVER) {
            val b = bytes[i].toInt() and 255
            // Every file is stored. A board that goes back to its menu without asking for more has finished.
            if (state == State.START && kind == Kind.END_OF_BATCH && b !in ANSWERS) {
                finish()
                return i
            }
            step(b)
            i++
        }
        return i
    }

    private fun cancelRun(b: Int): Boolean {
        cans = if (b == Xmodem.CAN) cans + 1 else 0
        if (cans == Xmodem.CANCEL_RUN) fail(TransferFault.CANCELLED_BY_BOARD)
        return b == Xmodem.CAN
    }

    private fun step(b: Int) {
        if (cancelRun(b)) return
        when (state) {
            State.START -> if (b == Xmodem.CRC || b == Xmodem.NAK) {
                if (!begun) host.fileStarted(0)
                begun = true
                if (kind != Kind.END_OF_BATCH) crc = batch || b == Xmodem.CRC
                try {
                    prepare()
                } catch (e: IOException) {
                    fail(TransferFault.UNREADABLE)
                }
            }
            // Until the block has left, an answer belongs to something older.
            State.WAIT -> if (!due) when (b) {
                Xmodem.ACK -> try {
                    accepted()
                } catch (e: IOException) {
                    fail(TransferFault.UNREADABLE)
                }
                Xmodem.NAK -> refused(checksums = true)
                // A board that could not read the header or the very first block asks for it again with "C". Those it
                // sent before the block reached it are still arriving at first and mean nothing.
                Xmodem.CRC -> if (confirmed == 0L && kind != Kind.END_OF_FILE && now - lastStep >= ASKED_AGAIN_MS) refused(checksums = false)
            }
            State.OVER -> {}
        }
    }

    /** Builds what [kind] says and hands it to [nextBlock]. */
    private fun prepare() {
        val f = files[current]
        packetData = 0
        packet = when (kind) {
            Kind.HEADER -> {
                val rest = files.subList(current, files.size)
                val bytes = if (rest.all { it.size != null }) rest.sumOf { it.size!! } else 0
                val info = encodeCp437(f.name) + byteArrayOf(0) +
                    (if (f.size != null) "${f.size} 0 0 0 ${rest.size} $bytes" else "").toByteArray(Charsets.US_ASCII)
                Xmodem.block(0, info, info.size, if (info.size < Xmodem.SMALL) Xmodem.SMALL else Xmodem.LARGE, crc = true, fill = 0)
            }
            Kind.DATA -> data(f) ?: return
            Kind.END_OF_FILE -> byteArrayOf(Xmodem.EOT.toByte())
            Kind.END_OF_BATCH -> Xmodem.block(0, ByteArray(0), 0, Xmodem.SMALL, crc = true, fill = 0)
        }
        state = State.WAIT
        due = true
        lastStep = now
    }

    /** The next block of the file, or null when the file is at its end or cannot go on. */
    private fun data(f: UploadFile): ByteArray? {
        if (stream == null) stream = f.open()
        if (bufFrom == bufTo && !fileEnded) fill()
        val have = bufTo - bufFrom
        val total = confirmed + have
        if (total > maxSize) {
            fail(TransferFault.TOO_LARGE)
            return null
        }
        // Checked as far as is known now, so a file that changed under us never gets a proper ending.
        if (f.size != null && (total > f.size || (fileEnded && total != f.size))) throw IOException("the file changed")
        if (have == 0) {
            kind = Kind.END_OF_FILE
            prepare()
            return null
        }
        // The rest of a file goes out in small blocks when that saves filler.
        val size = if (large && crc && have > Xmodem.LARGE - Xmodem.SMALL) Xmodem.LARGE else Xmodem.SMALL
        packetData = minOf(size, have)
        filler = size - packetData
        return Xmodem.block(number, buf.copyOfRange(bufFrom, bufFrom + packetData), packetData, size, crc)
    }

    private fun fill() {
        val s = stream ?: throw IOException("not open")
        bufFrom = 0
        bufTo = 0
        while (bufTo < buf.size) {
            val r = s.read(buf, bufTo, buf.size - bufTo)
            if (r < 0) {
                fileEnded = true
                break
            }
            bufTo += r
        }
    }

    private fun accepted() {
        errors = 0
        retries = 0
        lastStep = now
        when (kind) {
            Kind.HEADER -> {
                // The board asks once more before the data.
                kind = Kind.DATA
                state = State.START
            }
            Kind.DATA -> {
                confirmed += packetData
                bufFrom += packetData
                number = (number + 1) and 255
                prepare()
            }
            Kind.END_OF_FILE -> {
                close()
                host.fileDone()
                if (!batch) return finish()
                state = State.START
                if (current + 1 < files.size) {
                    current++
                    kind = Kind.HEADER
                    number = 1
                    confirmed = 0
                    bufFrom = 0
                    bufTo = 0
                    fileEnded = false
                    host.fileStarted(current)
                } else {
                    kind = Kind.END_OF_BATCH
                }
            }
            Kind.END_OF_BATCH -> finish()
        }
    }

    private fun refused(checksums: Boolean) {
        if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
        lineTrouble()
        // A board that asked for CRC and then fell back to checksums refuses the first block for ever.
        if (checksums && kind == Kind.DATA && !batch && confirmed == 0L && errors % 4 == 0) {
            crc = !crc
            return prepare()
        }
        due = true
        lastStep = now
    }

    override fun tick(now: Long) {
        this.now = now
        if (state == State.OVER) return
        val waited = now - lastStep
        when {
            state == State.WAIT && (due || waited < RETRY_MS) -> {}
            state == State.WAIT && kind == Kind.END_OF_BATCH -> finish()
            state == State.WAIT -> {
                if (++retries > MAX_RETRIES) return fail(TransferFault.NO_ANSWER)
                lineTrouble()
                due = true
                lastStep = now
            }
            kind == Kind.END_OF_BATCH -> if (waited >= RETRY_MS) finish()
            waited >= START_MS -> fail(TransferFault.NO_ANSWER)
        }
    }

    override fun nextBlock(now: Long): ByteArray? {
        this.now = now
        if (!due || state != State.WAIT) return null
        due = false
        lastStep = now
        return packet
    }

    override fun close() {
        try {
            stream?.close()
        } catch (ignored: IOException) {
        }
        stream = null
    }

    private fun finish() {
        close()
        state = State.OVER
        host.sessionDone()
    }

    private fun fail(fault: TransferFault) {
        if (state == State.OVER) return
        close()
        state = State.OVER
        host.failed(fault)
    }

    companion object {
        /** How long the board may take to ask for the first block or the next file. */
        const val START_MS = 90_000L
        const val RETRY_MS = 15_000L
        const val ASKED_AGAIN_MS = 1_000L
        const val MAX_RETRIES = 5
        const val MAX_ERRORS = 10
        private val ANSWERS = setOf(Xmodem.CRC, Xmodem.NAK, Xmodem.ACK, Xmodem.CAN)
    }
}
