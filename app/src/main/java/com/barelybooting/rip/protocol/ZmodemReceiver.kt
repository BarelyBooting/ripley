package com.barelybooting.rip.protocol

import java.io.IOException

/**
 * The receiving side of ZMODEM (#9): bytes in through [accept], replies out through [send], decisions through [host].
 * It never opens, names or places a file: each one waits for [acceptFile] or [skipFile]. A file starts at position 0,
 * or, after [checkPrefix], where an earlier download stopped ([resumeAt]). The board can ask for a command to be run
 * (ZCOMMAND); that ends the session.
 */
internal class ZmodemReceiver(
    private val send: (ByteArray) -> Unit,
    private val host: ReceiveHost,
    /** Ask the sender to escape control characters: the line may alter them (Telnet without binary). */
    private val escapeControls: Boolean,
    private val maxSize: Long,
) : ReceiveEngine, ZmodemParser.Events {
    /** After [ReceiveHost.sessionDone] what follows is [ZmodemTail]. */
    interface Host : ReceiveHost

    private enum class State { WAIT_FILE, DECIDE, CHECK, DATA, OVER }
    private enum class Expect { NOTHING, FILE_INFO, FILE_DATA, SETUP, IGNORED }

    private val parser = ZmodemParser(this)
    private var state = State.WAIT_FILE
    private var expect = Expect.NOTHING
    private var info = ByteArray(0)
    private var declared: Long? = null
    private var ackDue = false
    private var errors = 0
    private var retries = 0
    private var lastStep = 0L
    private var now = 0L
    private var decideSince = 0L
    private var checkUpTo = 0L
    private var beganAt = 0L

    override var received = 0L
        private set
    val over: Boolean get() = state == State.OVER

    override fun start(now: Long) {
        this.now = now
        ready()
    }

    /** Takes bytes from [from] on. Returns the index after the last one used: past the end of the session, none are. */
    override fun accept(bytes: ByteArray, from: Int, now: Long): Int {
        this.now = now
        var i = from
        while (i < bytes.size && state != State.OVER) parser.accept(bytes[i++].toInt())
        // One ZACK per read however many were asked for: only the newest position matters, and a board cannot use
        // a run of tiny subpackets to fill the outbound queue.
        if (ackDue && state != State.OVER) send(Zmodem.hexHeader(Zmodem.ZACK, received))
        ackDue = false
        return i
    }

    override fun acceptFile(now: Long) {
        if (state != State.DECIDE) return
        this.now = now
        beginAt(0)
    }

    private fun beginAt(position: Long) {
        state = State.DATA
        beganAt = position
        received = position
        errors = 0
        retries = 0
        askFrom()
    }

    /**
     * Asks the board for the CRC-32 of the file's first [bytes] bytes, to compare with a partial file kept from an
     * earlier session. The answer, or null when the board gives none, goes to [ReceiveHost.prefixChecked]; the caller
     * then calls [resumeAt], with 0 to start over.
     */
    fun checkPrefix(bytes: Long, now: Long) {
        if (state != State.DECIDE || bytes <= 0) return
        this.now = now
        state = State.CHECK
        checkUpTo = bytes
        retries = 0
        askCheck()
    }

    private fun askCheck() {
        lastStep = now
        send(Zmodem.hexHeader(Zmodem.ZCRC, checkUpTo))
    }

    /** No answer to [askCheck]: ask again, and after [CHECK_TRIES] take it that this board cannot say. */
    private fun checkAgain() {
        if (++retries >= CHECK_TRIES) host.prefixChecked(null) else askCheck()
    }

    fun resumeAt(position: Long, now: Long) {
        if (state != State.CHECK) return
        this.now = now
        beginAt(position)
    }

    override fun skipFile(now: Long) {
        if (state != State.DECIDE) return
        this.now = now
        state = State.WAIT_FILE
        retries = 0
        lastStep = now
        send(Zmodem.hexHeader(Zmodem.ZSKIP))
    }

    /** Repeats an unanswered request, and gives up after [MAX_RETRIES]. */
    override fun tick(now: Long) {
        this.now = now
        when (state) {
            State.WAIT_FILE, State.DATA -> if (now - lastStep >= RETRY_MS) {
                if (++retries > MAX_RETRIES) return fail(TransferFault.NO_ANSWER)
                if (state == State.DATA) askFrom() else ready()
            }
            // The person is choosing. A sender gives up after about a minute of silence; a repeated ZRINIT makes it
            // offer the same file again, which keeps it waiting.
            State.DECIDE -> when {
                now - decideSince >= DECIDE_MS -> fail(TransferFault.NO_ANSWER)
                now - lastStep >= KEEPALIVE_MS -> ready()
            }
            State.CHECK -> if (now - lastStep >= RETRY_MS) checkAgain()
            State.OVER -> {}
        }
    }

    private fun ready() {
        val flags = Zmodem.CANFDX or Zmodem.CANOVIO or Zmodem.CANFC32 or (if (escapeControls) Zmodem.ESCCTL else 0)
        lastStep = now
        send(Zmodem.hexHeader(Zmodem.ZRINIT, flags.toLong() shl 24))
    }

    private fun askFrom() {
        lastStep = now
        send(Zmodem.hexHeader(Zmodem.ZRPOS, received))
    }

    private fun fail(fault: TransferFault) {
        if (state == State.OVER) return
        state = State.OVER
        host.failed(fault)
    }

    override fun header(type: Int, arg: Long) {
        expect = Expect.NOTHING
        when (type) {
            Zmodem.ZRQINIT -> if (state == State.WAIT_FILE && now - lastStep >= REPEAT_MS) ready()
            Zmodem.ZSINIT -> follow(Expect.SETUP)
            Zmodem.ZFILE -> follow(Expect.FILE_INFO)
            Zmodem.ZDATA -> when {
                state != State.DATA -> follow(Expect.IGNORED)
                arg == received -> follow(Expect.FILE_DATA)
                else -> error()
            }
            Zmodem.ZCRC -> if (state == State.CHECK) host.prefixChecked(arg)
            Zmodem.ZEOF -> if (state == State.DATA && arg == received) endFile()
            Zmodem.ZFIN -> {
                val whole = state == State.WAIT_FILE
                send(Zmodem.hexHeader(Zmodem.ZFIN))
                if (whole) {
                    state = State.OVER
                    host.sessionDone()
                } else {
                    fail(TransferFault.ENDED_EARLY)
                }
            }
            Zmodem.ZCOMMAND -> fail(TransferFault.COMMAND_REFUSED)
            Zmodem.ZFREECNT -> send(Zmodem.hexHeader(Zmodem.ZACK, maxSize))
            Zmodem.ZCHALLENGE -> send(Zmodem.hexHeader(Zmodem.ZACK, arg))
            Zmodem.ZABORT, Zmodem.ZFERR, Zmodem.ZCAN -> fail(TransferFault.CANCELLED_BY_BOARD)
        }
    }

    private fun follow(e: Expect) {
        expect = e
        parser.expectData()
    }

    private fun endFile() {
        val want = declared
        if (want != null && want != received) return fail(TransferFault.SIZE_MISMATCH)
        if (!host.fileDone()) return fail(TransferFault.STORAGE)
        state = State.WAIT_FILE
        retries = 0
        ackDue = false
        ready()
    }

    override fun data(buf: ByteArray, len: Int, end: Int) {
        when (expect) {
            Expect.FILE_INFO -> fileInfo(buf.copyOf(len))
            Expect.FILE_DATA -> fileData(buf, len, end)
            Expect.SETUP -> send(Zmodem.hexHeader(Zmodem.ZACK))
            Expect.IGNORED, Expect.NOTHING -> {}
        }
    }

    private fun fileData(buf: ByteArray, len: Int, end: Int) {
        if (received + len > minOf(declared ?: maxSize, maxSize)) {
            return fail(if (received + len > maxSize) TransferFault.TOO_LARGE else TransferFault.SIZE_MISMATCH)
        }
        try {
            if (len > 0) host.write(buf, len)
        } catch (e: IOException) {
            return fail(TransferFault.STORAGE)
        }
        received += len
        if (len > 0) {
            // Only bytes count as progress: empty subpackets must not hold a stalled transfer open.
            errors = 0
            retries = 0
            lastStep = now
        }
        if (end == Zmodem.END_ACK || end == Zmodem.END_WAIT) ackDue = true
    }

    private fun fileInfo(raw: ByteArray) {
        when (state) {
            State.WAIT_FILE -> {
                info = raw
                val f = parse(raw)
                declared = f.size
                state = State.DECIDE
                decideSince = now
                lastStep = now
                host.offered(f)
            }
            // The same offer again is the answer to our keep-alive; a different one would swap the file under the dialog.
            State.DECIDE -> if (!raw.contentEquals(info)) fail(TransferFault.PROTOCOL)
            // A sender that does not know ZCRC offers the file again.
            State.CHECK -> if (raw.contentEquals(info)) checkAgain() else fail(TransferFault.PROTOCOL)
            State.DATA -> if (received == beganAt && raw.contentEquals(info)) askFrom() else fail(TransferFault.PROTOCOL)
            State.OVER -> {}
        }
    }

    override fun badHeader() = damaged()
    override fun badData() = damaged()

    private fun damaged() {
        when (state) {
            State.DATA -> error()
            State.WAIT_FILE -> if (expect == Expect.FILE_INFO || now - lastStep >= REPEAT_MS) {
                if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
                lastStep = now
                send(Zmodem.hexHeader(Zmodem.ZNAK))
            }
            else -> {}
        }
        expect = Expect.NOTHING
    }

    /**
     * Data was lost: ask again from the last good byte. What is already on its way still arrives and looks damaged
     * too, so only the first failure in a frame asks; [tick] repeats the request if no good frame follows.
     */
    private fun error() {
        if (expect == Expect.FILE_DATA || now - lastStep >= REPEAT_MS) {
            if (++errors > MAX_ERRORS) return fail(TransferFault.TOO_MANY_ERRORS)
            askFrom()
        }
        expect = Expect.NOTHING
    }

    override fun cancelled() = fail(TransferFault.CANCELLED_BY_BOARD)

    companion object {
        const val RETRY_MS = 10_000L
        const val KEEPALIVE_MS = 20_000L
        const val DECIDE_MS = 5 * 60_000L
        const val MAX_RETRIES = 6
        const val MAX_ERRORS = 15
        const val CHECK_TRIES = 3
        private const val REPEAT_MS = 1_000L

        /** ZFILE data: name, NUL, then "size mtime mode serial files-left bytes-left", every field optional. */
        fun parse(raw: ByteArray): OfferedFile {
            val nul = raw.indexOf(0).let { if (it < 0) raw.size else it }
            val rest = if (nul < raw.size) String(raw, nul + 1, raw.size - nul - 1, Charsets.ISO_8859_1).substringBefore('\u0000') else ""
            val f = rest.take(200).split(' ')
            fun number(i: Int): Long? = f.getOrNull(i)?.takeIf { s -> s.length in 1..18 && s.all { it in '0'..'9' } }?.toLong()
            // The count includes this file.
            val left = (number(4) ?: 1L).coerceIn(1, 10_000).toInt()
            return OfferedFile(raw.copyOf(nul), number(0), left - 1, stamp = f.getOrElse(1) { "" }.take(24), bytesLeft = number(5))
        }
    }
}
