package com.barelybooting.rip.protocol

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32

/**
 * The sending side of ZMODEM (#9), one or more files per session. Short frames go out through [send]; the file itself is
 * pulled with [nextBlock], so the caller sets the pace and nothing piles up in the outbound queue.
 *
 * At most [WINDOW] bytes are ever unconfirmed: every block asks for a ZACK. That keeps the progress figure honest
 * (bytes the board has, not bytes in a socket buffer), and it makes "no answer for a minute" mean what it says.
 */
internal class ZmodemSender(
    private val files: List<UploadFile>,
    private val send: (ByteArray) -> Unit,
    private val host: SendHost,
    private val maxSize: Long,
) : SendEngine, ZmodemParser.Events {
    constructor(name: String, size: Long?, open: () -> InputStream, send: (ByteArray) -> Unit, host: SendHost, maxSize: Long) :
        this(listOf(UploadFile(name, size, open)), send, host, maxSize)

    /** After [SendHost.sessionDone] what follows is [ZmodemTail]. */
    interface Host : SendHost

    private enum class State { OFFERED, SENDING, SENT, CLOSING, OVER }

    private val parser = ZmodemParser(this)
    private var state = State.OFFERED
    private var crc32 = false
    private var segment = 0
    private var current = 0
    private var sentFiles = 0
    private var skippedFiles = 0
    private var stream: InputStream? = null
    private var streamAt = 0L
    private var at = 0L
    private var farthest = 0L
    private var newFrame = true
    private var waiting = false
    private var quietUntil = 0L
    private var crcWanted = -1L
    private var errors = 0
    private var retries = 0
    private var lastStep = 0L
    private var now = 0L
    private val piece = ByteArray(PIECE)

    override var confirmed = 0L
        private set
    override var startedAt = 0L
        private set
    val over: Boolean get() = state == State.OVER

    /** [capabilities] is the argument of the board's ZRINIT. */
    fun start(capabilities: Long, now: Long) {
        this.now = now
        capabilities(capabilities)
        host.fileStarted(0)
        offer()
    }

    /** Offers the file after the current one, or says goodbye when there is none. */
    private fun nextFile() {
        close()
        errors = 0
        retries = 0
        if (current + 1 >= files.size) return goodbye()
        current++
        at = 0
        farthest = 0
        confirmed = 0
        startedAt = 0
        newFrame = true
        waiting = false
        quietUntil = 0
        crcWanted = -1
        state = State.OFFERED
        host.fileStarted(current)
        offer()
    }

    private fun capabilities(arg: Long) {
        val flags = (arg shr 24).toInt()
        crc32 = flags and Zmodem.CANFC32 != 0
        val buffer = (arg and 0xffff).toInt()
        val streams = flags and Zmodem.CANFDX != 0 && flags and Zmodem.CANOVIO != 0
        // A receiver that cannot take data while it stores it, or that names a buffer size, gets one piece at a time.
        segment = if (streams && buffer == 0) 0 else if (buffer == 0) PIECE else buffer.coerceIn(MIN_SEGMENT, BLOCK)
    }

    override fun accept(bytes: ByteArray, from: Int, now: Long): Int {
        this.now = now
        var i = from
        while (i < bytes.size && state != State.OVER) parser.accept(bytes[i++].toInt())
        return i
    }

    override fun tick(now: Long) {
        this.now = now
        if (state == State.OVER || now - lastStep < RETRY_MS) return
        if (state == State.SENDING && !waiting && at - confirmed < WINDOW) return
        if (++retries > MAX_RETRIES) {
            // The file is already stored by then; a missing goodbye does not change that.
            if (state == State.CLOSING) finish() else fail(TransferFault.NO_ANSWER)
            return
        }
        when (state) {
            State.OFFERED -> offer()
            State.SENT -> { lastStep = now; send(Zmodem.hexHeader(Zmodem.ZEOF, at)) }
            State.CLOSING -> goodbye()
            else -> lastStep = now
        }
    }

    override fun nextBlock(now: Long): ByteArray? {
        this.now = now
        return try {
            if (crcWanted >= 0) {
                answerCrc()
                null
            } else if (state != State.SENDING || waiting || now < quietUntil || at - confirmed >= WINDOW) {
                null
            } else {
                block()
            }
        } catch (e: IOException) {
            fail(TransferFault.UNREADABLE)
            null
        }
    }

    private fun block(): ByteArray? {
        seek()
        val out = ByteArrayOutputStream(2 * BLOCK)
        if (newFrame) Zmodem.binHeader(out, Zmodem.ZDATA, at, crc32)
        newFrame = false
        val limit = if (segment > 0) segment else BLOCK
        var done = 0
        while (true) {
            val want = minOf(PIECE, limit - done)
            val n = fill(want)
            if (at + n > maxSize) {
                fail(TransferFault.TOO_LARGE)
                return null
            }
            at += n
            farthest = maxOf(farthest, at)
            done += n
            if (n < want) {
                Zmodem.subpacket(out, piece, n, Zmodem.END_FRAME, crc32)
                newFrame = true
                state = State.SENT
                retries = 0
                lastStep = now
                out.write(Zmodem.hexHeader(Zmodem.ZEOF, at))
                break
            }
            if (done == limit) {
                waiting = segment > 0
                newFrame = waiting
                Zmodem.subpacket(out, piece, n, if (waiting) Zmodem.END_WAIT else Zmodem.END_ACK, crc32)
                break
            }
            Zmodem.subpacket(out, piece, n, Zmodem.END_MORE, crc32)
        }
        return out.toByteArray()
    }

    /** Moves the file to [at]. Going back means opening it again: not every document can seek. */
    private fun seek() {
        if (stream == null || streamAt > at) {
            close()
            stream = files[current].open()
            streamAt = 0
        }
        while (streamAt < at) {
            val n = fill(minOf(PIECE.toLong(), at - streamAt).toInt())
            if (n == 0) throw IOException("file is shorter than before")
        }
    }

    private fun fill(want: Int): Int {
        val s = stream ?: throw IOException("not open")
        var n = 0
        while (n < want) {
            val r = s.read(piece, n, want - n)
            if (r < 0) break
            n += r
        }
        streamAt += n
        return n
    }

    /** Some receivers compare a file they already have before they decide. */
    private fun answerCrc() {
        val limit = crcWanted
        crcWanted = -1
        val c = CRC32()
        files[current].open().use { s ->
            var left = if (limit == 0L) maxSize else minOf(limit, maxSize)
            while (left > 0) {
                val r = s.read(piece, 0, minOf(piece.size.toLong(), left).toInt())
                if (r < 0) break
                c.update(piece, 0, r)
                left -= r
            }
        }
        send(Zmodem.hexHeader(Zmodem.ZCRC, c.value))
    }

    private fun offer() {
        lastStep = now
        val out = ByteArrayOutputStream()
        // ZF0 = 1: store the bytes as they are, no line-end conversion.
        Zmodem.binHeader(out, Zmodem.ZFILE, 1L shl 24, crc32)
        // No modification time and no mode: the board has no use for either.
        val f = files[current]
        val rest = files.subList(current, files.size)
        // Files and bytes left count this one. Without every size the byte count would be a guess, so 0: not known.
        val bytes = if (rest.all { it.size != null }) rest.sumOf { it.size!! } else 0
        val info = encodeCp437(f.name) + byteArrayOf(0) + (if (f.size != null) "${f.size} 0 0 0 ${rest.size} $bytes" else "").toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        Zmodem.subpacket(out, info, info.size, Zmodem.END_WAIT, crc32)
        send(out.toByteArray())
    }

    private fun goodbye() {
        state = State.CLOSING
        lastStep = now
        send(Zmodem.hexHeader(Zmodem.ZFIN))
    }

    private fun finish() {
        close()
        state = State.OVER
        if (sentFiles == 0 && skippedFiles > 0) host.failed(TransferFault.REFUSED_BY_BOARD) else host.sessionDone()
    }

    private fun fail(fault: TransferFault) {
        if (state == State.OVER) return
        close()
        state = State.OVER
        host.failed(fault)
    }

    override fun close() {
        try {
            stream?.close()
        } catch (ignored: IOException) {
        }
        stream = null
    }

    override fun header(type: Int, arg: Long) {
        when (type) {
            Zmodem.ZRINIT -> when (state) {
                // Boards repeat ZRINIT while the person picks a file, so one may still be on its way here.
                State.OFFERED -> { capabilities(arg); if (now - lastStep >= REPEAT_MS) offer() }
                State.SENT -> {
                    retries = 0
                    confirmed = at
                    sentFiles++
                    host.fileDone()
                    nextFile()
                }
                else -> {}
            }
            Zmodem.ZRPOS -> position(arg)
            Zmodem.ZACK -> if (state == State.SENDING || state == State.SENT) {
                if (arg in (confirmed + 1)..at) {
                    confirmed = arg
                    errors = 0
                    retries = 0
                    lastStep = now
                }
                if (arg == at) waiting = false
            }
            Zmodem.ZSKIP -> if (state == State.OFFERED || state == State.SENDING || state == State.SENT) {
                host.dropBlocks()
                skippedFiles++
                host.fileSkipped()
                nextFile()
            }
            Zmodem.ZCRC -> if (state == State.OFFERED) { crcWanted = arg; lastStep = now }
            Zmodem.ZNAK -> if (state == State.OFFERED) refusedOnce { offer() }
            Zmodem.ZCHALLENGE -> send(Zmodem.hexHeader(Zmodem.ZACK, arg))
            Zmodem.ZFIN -> if (state == State.CLOSING) {
                send(SIGN_OFF)
                finish()
            } else {
                fail(TransferFault.ENDED_EARLY)
            }
            Zmodem.ZABORT, Zmodem.ZFERR, Zmodem.ZCAN -> fail(TransferFault.CANCELLED_BY_BOARD)
        }
    }

    private fun position(arg: Long) {
        if (state != State.OFFERED && state != State.SENDING && state != State.SENT) return
        // rz repeats itself for every few KB of stale data. Nothing went out since the last time, so nothing changes.
        if (state == State.SENDING && newFrame && !waiting && arg == at) {
            if (quietUntil > 0) quietUntil = now + QUIET_MS
            return
        }
        // Past anything ever sent is not a position the board can be at. It may well be past [at]: a repeated ZRPOS
        // that arrives late moves us back behind a board that has gone on since. The first one may skip ahead (resume).
        val end = if (state == State.OFFERED) (files[current].size ?: maxSize) else farthest
        if (arg > end) return fail(TransferFault.PROTOCOL)
        refusedOnce {
            if (state != State.OFFERED) { host.dropBlocks(); quietUntil = now + QUIET_MS } else startedAt = arg
            state = State.SENDING
            at = arg
            farthest = maxOf(farthest, at)
            confirmed = arg
            newFrame = true
            waiting = false
            lastStep = now
        }
    }

    private inline fun refusedOnce(again: () -> Unit) {
        if (++errors > MAX_ERRORS) fail(TransferFault.TOO_MANY_ERRORS) else again()
    }

    override fun badHeader() {}
    override fun data(buf: ByteArray, len: Int, end: Int) {}
    override fun badData() {}
    override fun cancelled() = fail(TransferFault.CANCELLED_BY_BOARD)

    companion object {
        /** Subpacket size: the specification's largest, which every receiver takes. */
        const val PIECE = 1024
        const val BLOCK = 8 * PIECE

        /**
         * Also the most that can be stale after an error. rz asks again every few KB of stale data and cancels at the
         * twentieth time: 256 KB made one damaged byte fatal and 64 KB still did now and then (ZmodemInteropTest).
         * At 32 KB an upload still reaches about 300 KB a second over a 100 ms round trip.
         */
        const val WINDOW = 32 * 1024L
        const val RETRY_MS = 10_000L

        /**
         * After going back, nothing is sent until the board has asked for nothing this long. Starting again at the first
         * request made the fresh data stale at the next one, and so on until rz gave up: 8 of 604 damaged uploads, 1 of 604 since.
         */
        const val QUIET_MS = 200L
        const val MAX_RETRIES = 6
        const val MAX_ERRORS = 20
        private const val MIN_SEGMENT = 32
        private const val REPEAT_MS = 3_000L
        private val SIGN_OFF: ByteArray get() = "OO".toByteArray(Charsets.US_ASCII)
    }
}
