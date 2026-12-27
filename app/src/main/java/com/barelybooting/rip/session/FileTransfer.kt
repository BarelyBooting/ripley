package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.OfferedFile
import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.protocol.Zmodem
import com.barelybooting.rip.protocol.ZmodemReceiver
import com.barelybooting.rip.protocol.ZmodemSender
import com.barelybooting.rip.protocol.ZmodemStart
import com.barelybooting.rip.protocol.ZmodemTail
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Where a download goes: one document the person chose. Implemented by TransferFiles; tests use memory. */
interface TransferSink {
    /** Free bytes where the document lives, or null when the provider does not say. */
    val free: Long?

    /** Opens the document for writing, which empties it. */
    @Throws(IOException::class)
    fun open()

    @Throws(IOException::class)
    fun write(buf: ByteArray, len: Int)

    /** Finishes the document. An error here means it is not whole. */
    @Throws(IOException::class)
    fun commit()

    /** Closes and removes the document. False when it could not be removed. One that was never opened is only removed if empty. */
    fun discard(): Boolean
}

/** The document the person chose to upload. */
interface TransferSource {
    val name: String
    val size: Long?

    @Throws(IOException::class)
    fun open(): InputStream
}

/** What the person sees (TransferDialogs). Null in the flow means no transfer. */
sealed interface TransferState {
    /** While true the dialog owns the session: typed keys are not sent, because they would land in the transfer. */
    val busy: Boolean get() = true

    /** The board started a transfer. Nothing has been answered yet, so the terminal still works underneath. */
    data class Offer(val upload: Boolean) : TransferState {
        override val busy get() = false
    }

    /** Agreed to a download; the board has not named a file yet. */
    data object Waiting : TransferState

    /** One file on offer. [name] is the cleaned suggestion. */
    data class File(val name: String, val size: Long?, val filesAfter: Int, val tooLarge: Boolean, val notice: TransferNotice?) : TransferState
    data class Running(val name: String, val upload: Boolean, val done: Long, val total: Long?, val bytesPerSecond: Long) : TransferState

    /** Stopped; bytes still on their way are being thrown away. */
    data object Stopping : TransferState

    /** [fault] null: every file taken is whole. [partial]: an incomplete document could not be removed. */
    data class Ended(val upload: Boolean, val name: String?, val files: Int, val fault: TransferFault?, val partial: Partial) : TransferState {
        override val busy get() = false
    }

    enum class Partial { NONE, REMOVED, LEFT_BEHIND }
}

enum class TransferNotice { NO_SPACE, CANNOT_OPEN }

/**
 * Stands between the connection and the terminal (#9). Until the person agrees to a transfer every received byte goes
 * to [terminal], except the start header itself; from then until the transfer is over, none does.
 *
 * Plain Kotlin: the caller holds one lock around every call, calls [tick] and [nextBlock] while [active], and supplies
 * the clock. Nothing is sent, opened or stored without a call that comes from a button.
 */
class FileTransfer(
    /** An ordinary, ordered write to the board. */
    private val send: (ByteArray) -> Unit,
    /** Forget file blocks that are queued but not yet written. */
    private val dropBlocks: () -> Unit,
    private val terminal: (ByteArray) -> Unit,
    /** True when the connection delivers every byte value unchanged (SSH, or Telnet after binary was agreed). */
    private val clean: () -> Boolean,
    private val show: (TransferState?) -> Unit,
    private val clock: () -> Long,
    private val maxSize: Long = MAX_FILE,
) {
    private enum class Phase { TERMINAL, RECEIVE, SEND, TAIL, DRAIN }

    private var phase = Phase.TERMINAL
    private val start = ZmodemStart(::toTerminal, ::started)
    private var offer: TransferState.Offer? = null
    private var capabilities = 0L
    private var quietUntil = 0L
    private var cancelRun = 0

    private var receiver: ZmodemReceiver? = null
    private var sender: ZmodemSender? = null
    private var tail = ZmodemTail(false)
    private var sink: TransferSink? = null
    private var file: TransferState.File? = null
    private var name = ""
    private var total: Long? = null
    private var files = 0
    private var beganAt = 0L
    private var shownAt = 0L

    private val drained = ByteArrayOutputStream()
    private var drainRun = 0
    private var drainSince = 0L
    private var lastByteAt = 0L

    /** The caller must keep calling [tick] and [nextBlock]. */
    val active: Boolean get() = phase != Phase.TERMINAL

    // ---- received bytes ----

    fun receive(bytes: ByteArray) {
        var from = 0
        lastByteAt = clock()
        while (from < bytes.size) {
            when (phase) {
                Phase.TERMINAL -> {
                    start.accept(bytes, from)
                    return
                }
                Phase.RECEIVE -> from = receiver!!.accept(bytes, from, lastByteAt).also { progress() }
                Phase.SEND -> from = sender!!.accept(bytes, from, lastByteAt).also { progress() }
                Phase.TAIL -> {
                    if (tail.accept(bytes[from].toInt() and 255)) from++
                    if (tail.done) endTail()
                }
                Phase.DRAIN -> from = drain(bytes, from)
            }
        }
    }

    /** The connection is gone. Safe to call more than once. */
    fun connectionEnded() {
        when (phase) {
            Phase.TERMINAL -> {
                start.finish()
                withdrawOffer()
            }
            Phase.RECEIVE, Phase.SEND -> end(TransferFault.CONNECTION_LOST)
            Phase.TAIL -> { tail.stop(); endTail() }
            Phase.DRAIN -> endDrain()
        }
        phase = Phase.TERMINAL
    }

    private fun started(type: Int, arg: Long) {
        // Right after a refusal the board may still repeat its header; the dialog must not come straight back.
        if (clock() < quietUntil) return
        capabilities = arg
        val o = TransferState.Offer(upload = type == Zmodem.ZRINIT)
        if (o != offer) show(o)
        offer = o
        cancelRun = 0
    }

    /** While an offer stands, or just after a refusal, the board's own cancel string is not text either. */
    private fun toTerminal(b: ByteArray) {
        if (offer == null && clock() >= quietUntil) {
            cancelRun = 0
            return terminal(b)
        }
        val out = ByteArrayOutputStream(b.size)
        for (x in b) {
            val v = x.toInt()
            if (v == Zmodem.ZDLE) {
                if (++cancelRun == Zmodem.CANCEL_RUN) withdrawOffer()
            } else if (v != 8 || cancelRun == 0) {
                cancelRun = 0
                out.write(v)
            }
        }
        if (out.size() > 0) terminal(out.toByteArray())
    }

    private fun withdrawOffer() {
        if (offer == null) return
        offer = null
        show(null)
    }

    // ---- the person's choices ----

    /** "Receive" on a download offer. Only now does the board get an answer. */
    fun acceptDownload() {
        if (phase != Phase.TERMINAL || offer?.upload != false) return
        begin(Phase.RECEIVE)
        show(TransferState.Waiting)
        receiver = ZmodemReceiver(send, receiving, escapeControls = !clean(), maxSize = maxSize).also { it.start(clock()) }
    }

    /** "Refuse" on an offer. */
    fun refuse() {
        if (phase != Phase.TERMINAL || offer == null) return
        withdrawOffer()
        quietUntil = clock() + QUIET_MS
        cancelRun = 0
        send(Zmodem.CANCEL)
    }

    /** True while a chosen document can be used; the caller removes one it created when this is false. */
    val wantsSink: Boolean get() = phase == Phase.RECEIVE && file != null

    /** The person chose where the offered file goes. Returns false when [s] was not used. */
    fun saveTo(s: TransferSink): Boolean {
        val f = file
        if (!wantsSink || f == null || f.tooLarge) return false
        val free = s.free
        if (free != null && f.size != null && f.size > free) {
            notice(TransferNotice.NO_SPACE)
            return false
        }
        try {
            s.open()
        } catch (e: IOException) {
            notice(TransferNotice.CANNOT_OPEN)
            return false
        }
        sink = s
        file = null
        name = f.name
        total = f.size
        running()
        receiver?.acceptFile(clock())
        return true
    }

    private fun notice(n: TransferNotice) {
        val f = file ?: return
        file = f.copy(notice = n).also(show)
    }

    fun skipFile() {
        if (!wantsSink) return
        file = null
        show(TransferState.Waiting)
        receiver?.skipFile(clock())
    }

    /** The person picked a file for the board. */
    fun upload(source: TransferSource): Boolean {
        if (phase != Phase.TERMINAL || offer?.upload != true) return false
        begin(Phase.SEND)
        name = TransferName.clean(source.name)
        total = source.size
        val size = source.size
        if (size != null && size > maxSize) {
            end(TransferFault.TOO_LARGE)
            return true
        }
        running()
        sender = ZmodemSender(name, size, source::open, send, sending, maxSize).also { it.start(capabilities, clock()) }
        return true
    }

    fun cancel() {
        if (phase == Phase.RECEIVE || phase == Phase.SEND) end(TransferFault.CANCELLED_HERE)
    }

    private fun begin(p: Phase) {
        offer = null
        phase = p
        files = 0
        name = ""
        total = null
    }

    // ---- time and output ----

    fun tick() {
        val now = clock()
        when (phase) {
            Phase.TERMINAL -> {}
            Phase.RECEIVE -> receiver?.tick(now)
            Phase.SEND -> sender?.tick(now)
            Phase.TAIL -> if (now - drainSince >= TAIL_MS) { tail.stop(); endTail() }
            Phase.DRAIN -> if (now - lastByteAt >= DRAIN_QUIET_MS || now - drainSince >= DRAIN_MAX_MS) endDrain()
        }
    }

    fun nextBlock(): ByteArray? = if (phase == Phase.SEND) sender?.nextBlock(clock()) else null

    private fun running() {
        beganAt = clock()
        shownAt = beganAt
        show(TransferState.Running(name, phase == Phase.SEND, 0, total, 0))
    }

    /** At most a few updates a second, however fast the bytes come. */
    private fun progress() {
        val now = clock()
        if (now - shownAt < SHOW_MS) return
        val done = if (phase == Phase.SEND) sender?.confirmed else if (sink != null) receiver?.received else null
        if (done == null) return
        shownAt = now
        show(TransferState.Running(name, phase == Phase.SEND, done, total, done * 1000 / maxOf(1, now - beganAt)))
    }

    // ---- what the protocol reports ----

    private val receiving = object : ZmodemReceiver.Host {
        override fun offered(file: OfferedFile) {
            val f = TransferState.File(
                TransferName.clean(file.rawName), file.size, file.filesAfter,
                tooLarge = (file.size ?: 0) > maxSize, notice = null,
            )
            this@FileTransfer.file = f
            show(f)
        }

        override fun write(buf: ByteArray, len: Int) = (sink ?: throw IOException("no document")).write(buf, len)

        override fun fileDone(): Boolean {
            try {
                (sink ?: return false).commit()
            } catch (e: IOException) {
                return false
            }
            sink = null
            files++
            show(TransferState.Waiting)
            return true
        }

        override fun sessionDone() = finished(ZmodemTail(signOff = true))
        override fun failed(fault: TransferFault) = end(fault)
    }

    private val sending = object : ZmodemSender.Host {
        override fun dropBlocks() = this@FileTransfer.dropBlocks()
        override fun fileDone() { files = 1 }
        override fun sessionDone() = finished(ZmodemTail(signOff = false))
        override fun failed(fault: TransferFault) = end(fault)
    }

    private fun finished(t: ZmodemTail) {
        val upload = phase == Phase.SEND
        show(TransferState.Ended(upload, name.takeIf { files > 0 }, files, null, TransferState.Partial.NONE))
        clear()
        tail = t
        drainSince = clock()
        phase = Phase.TAIL
    }

    private fun endTail() {
        phase = Phase.TERMINAL
        if (tail.leftover.isNotEmpty()) start.accept(tail.leftover)
    }

    /** Every way a transfer can stop short comes through here: the document goes, the board is told, the stream settles. */
    private fun end(fault: TransferFault) {
        val upload = phase == Phase.SEND
        val s = sink
        val partial = when {
            s == null -> TransferState.Partial.NONE
            s.discard() -> TransferState.Partial.REMOVED
            else -> TransferState.Partial.LEFT_BEHIND
        }
        ended = TransferState.Ended(upload, name.ifEmpty { null }, files, fault, partial)
        clear()
        if (fault == TransferFault.CONNECTION_LOST) {
            phase = Phase.TERMINAL
            show(ended)
            return
        }
        if (fault == TransferFault.REFUSED_BY_BOARD) {
            // The board answered properly and the session closed as it should.
            show(ended)
            tail = ZmodemTail(signOff = false)
            drainSince = clock()
            phase = Phase.TAIL
            return
        }
        dropBlocks()
        if (fault != TransferFault.CANCELLED_BY_BOARD) send(Zmodem.CANCEL)
        show(TransferState.Stopping)
        phase = Phase.DRAIN
        drained.reset()
        drainRun = if (fault == TransferFault.CANCELLED_BY_BOARD) Zmodem.CANCEL_RUN else 0
        drainSince = clock()
        lastByteAt = drainSince
    }

    private var ended: TransferState.Ended? = null

    private fun clear() {
        sender?.close()
        sender = null
        receiver = null
        sink = null
        file = null
    }

    // ---- settling after a stop ----

    /**
     * Throws away what the board sent before it noticed. Its own cancel string marks the end of that exactly; after
     * it, the first byte that is not CAN or backspace is the board's text again.
     */
    private fun drain(bytes: ByteArray, from: Int): Int {
        for (i in from until bytes.size) {
            val b = bytes[i].toInt() and 255
            if (drainRun >= Zmodem.CANCEL_RUN) {
                if (b == Zmodem.ZDLE || b == 8) continue
                drained.reset()
                endDrain()
                return i
            }
            if (b == Zmodem.ZDLE) {
                drainRun++
                continue
            }
            drainRun = 0
            if (drained.size() >= KEEP_TEXT) drained.reset()
            // Only text since the last byte that cannot be text: see [endDrain].
            if (b in 0x20..0x7e || b == 13 || b == 10 || b == 27) drained.write(b) else drained.reset()
        }
        return bytes.size
    }

    /**
     * Not every board cancels back; some just print their menu. When the line went quiet without a cancel string, the
     * run of plain text that arrived last is most likely that menu or prompt, so it is shown rather than lost.
     */
    private fun endDrain() {
        phase = Phase.TERMINAL
        val last = drained.toByteArray()
        drained.reset()
        show(ended)
        ended = null
        if (last.size >= MIN_TEXT) start.accept(last)
    }

    companion object {
        /** Largest file taken or sent. */
        const val MAX_FILE = 1L shl 30
        const val QUIET_MS = 5_000L
        const val SHOW_MS = 250L
        const val TAIL_MS = 2_000L
        const val DRAIN_QUIET_MS = 1_000L
        const val DRAIN_MAX_MS = 30_000L
        private const val KEEP_TEXT = 8192
        private const val MIN_TEXT = 8
    }
}
