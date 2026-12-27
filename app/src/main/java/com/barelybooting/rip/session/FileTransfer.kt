package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.protocol.OfferedFile
import com.barelybooting.rip.protocol.ReceiveEngine
import com.barelybooting.rip.protocol.ReceiveHost
import com.barelybooting.rip.protocol.SendEngine
import com.barelybooting.rip.protocol.SendHost
import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.protocol.UploadFile
import com.barelybooting.rip.protocol.Wire
import com.barelybooting.rip.protocol.XmodemReceiver
import com.barelybooting.rip.protocol.XmodemSender
import com.barelybooting.rip.protocol.Zmodem
import com.barelybooting.rip.protocol.ZmodemReceiver
import com.barelybooting.rip.protocol.ZmodemSender
import com.barelybooting.rip.protocol.ZmodemStart
import com.barelybooting.rip.protocol.ZmodemTail
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32

/** Where a download goes: one document the person chose. Implemented by TransferFiles; tests use memory. */
interface TransferSink {
    /** Free bytes where the document lives, or null when the provider does not say. */
    val free: Long?

    /** What the person called it, or null when the provider does not say. */
    val name: String? get() = null

    /** Opens the document for writing, which empties it. A second call empties it again. */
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

/** The folder the person chose for a whole batch. */
interface TransferFolder {
    /** A new, empty document in it. Never one that was there before. */
    @Throws(IOException::class)
    fun create(name: String): TransferSink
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

    /** The person opened the transfer menu, for a protocol that does not announce itself. The board knows nothing yet. */
    data object Menu : TransferState {
        override val busy get() = false
    }

    /** The board started a transfer. Nothing has been answered yet, so the terminal still works underneath. */
    data class Offer(val upload: Boolean) : TransferState {
        override val busy get() = false
    }

    /** Agreed to a transfer; no file is moving yet. */
    data object Waiting : TransferState

    /**
     * One file on offer. [name] is the cleaned suggestion. [keptBytes] of it are here from an earlier, broken download.
     * [canSkip] is false in YMODEM, which cannot pass over one file.
     */
    data class File(
        val name: String, val size: Long?, val filesAfter: Int, val tooLarge: Boolean, val notice: TransferNotice?,
        val keptBytes: Long? = null, val canSkip: Boolean = true,
    ) : TransferState
    data class Running(
        val name: String, val upload: Boolean, val done: Long, val total: Long?, val bytesPerSecond: Long,
        val batch: Batch? = null, val note: TransferNote? = null,
    ) : TransferState

    /** Stopped; bytes still on their way are being thrown away. */
    data object Stopping : TransferState

    /**
     * [fault] null: every file taken is whole. [partial]: an incomplete document could not be removed. [skipped]: files
     * the board did not want. [filler]: bytes at the end of a file that may be the protocol's filler. [keep]: a private
     * copy of this many bytes waits for the person's word; [keepFailed]: they said yes and it could not be kept.
     */
    data class Ended(
        val upload: Boolean, val name: String?, val files: Int, val fault: TransferFault?, val partial: Partial,
        val skipped: Int = 0, val filler: Int = 0, val keep: Long? = null, val keepFailed: Boolean = false,
    ) : TransferState {
        override val busy get() = false
    }

    /** File [index] of [count], with [done] bytes in the files before it. [total] is null when the sizes are not known. */
    data class Batch(val index: Int, val count: Int, val done: Long, val total: Long?)

    enum class Partial { NONE, REMOVED, LEFT_BEHIND }
}

enum class TransferNotice { NO_SPACE, CANNOT_OPEN }

/** How a download that continues an earlier one is going. RESTARTED: the kept part could not be confirmed. */
enum class TransferNote { CHECKING, CONTINUED, RESTARTED }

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
    /** Broken downloads from this board, or null to keep none. */
    private val partials: Partials? = null,
    /** Reads and writes the line another way; see [Wire.Framing]. */
    private val frame: (Wire.Framing) -> Unit = {},
) {
    private enum class Phase { TERMINAL, RECEIVE, SEND, TAIL, DRAIN }

    private var phase = Phase.TERMINAL
    private val start = ZmodemStart(::toTerminal, ::started)
    private var offer: TransferState.Offer? = null
    private var capabilities = 0L
    private var quietUntil = 0L
    private var cancelRun = 0

    private var receiver: ReceiveEngine? = null
    private var sender: SendEngine? = null
    private var tail = ZmodemTail(false)
    private var sink: TransferSink? = null
    private var file: TransferState.File? = null
    private var name = ""
    private var total: Long? = null
    private var files = 0
    private var skipped = 0
    private var filler = 0
    private var moving = false
    private var note: TransferNote? = null
    private var beganAt = 0L
    private var beganBytes = 0L
    private var shownAt = 0L
    private var gone = false
    private var framing = Wire.Framing.TERMINAL

    // The batch: what is being sent, or how far the board's own count goes.
    private var uploads = emptyList<UploadFile>()
    private var uploading = 0
    private var earlierBytes = 0L
    private var filesAfter = 0
    private var bytesLeft: Long? = null

    // "Save all in one folder" covers this many more files and bytes; then the person is asked again.
    private var folder: TransferFolder? = null
    private var folderFiles = 0
    private var folderBytes = 0L

    // The private copy of a ZMODEM download, and one that waits for "keep" or "delete".
    private var key: PartialKey? = null
    private var copy: Partial? = null
    private var restore: Restore? = null
    private var undecided: Partial? = null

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
        gone = true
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

    /** The person chose YMODEM and "receive". False when a transfer is on offer or running, or the session is over. */
    fun receiveYmodem(): Boolean {
        if (!startsByHand()) return false
        begin(Phase.RECEIVE)
        frameFor(Wire.Framing.FILE)
        show(TransferState.Waiting)
        receiver = XmodemReceiver(send, receiving, batch = true, maxSize, ::lineTrouble).also { it.start(clock()) }
        return true
    }

    /** The same for XMODEM, which has no names: [s] is chosen first, and opened when the first block is here. */
    fun receiveXmodem(s: TransferSink): Boolean {
        if (!startsByHand()) return false
        begin(Phase.RECEIVE)
        sink = s
        name = s.name ?: TransferName.FALLBACK
        frameFor(Wire.Framing.FILE)
        show(TransferState.Waiting)
        receiver = XmodemReceiver(send, receiving, batch = false, maxSize, ::lineTrouble).also { it.start(clock()) }
        return true
    }

    private fun startsByHand(): Boolean = phase == Phase.TERMINAL && offer == null && !gone

    /**
     * XMODEM and YMODEM blocks are raw. A board that does not follow the Telnet rules for CR, NUL and 0xff changes the
     * same block the same way every time, so before each new try the line is read, or written, the next way. One that
     * works stays. Not needed where every byte arrives as sent.
     */
    private fun lineTrouble() {
        if (clean()) return
        frameFor(FILE_FRAMINGS[(FILE_FRAMINGS.indexOf(framing) + 1) % FILE_FRAMINGS.size])
    }

    private fun frameFor(f: Wire.Framing) {
        if (f == framing) return
        framing = f
        frame(f)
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

    /** The person chose where the offered file goes; [resume]: and to go on from the kept part. Returns false when [s] was not used. */
    fun saveTo(s: TransferSink, resume: Boolean = false): Boolean {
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
        val k = key
        val kept = if (resume && k != null) partials?.resume(k) else null
        restore = kept?.let { Restore(it) }
        copy = kept ?: k?.let { partials?.start(it) }
        note = if (kept != null) TransferNote.CHECKING else if (resume) TransferNote.RESTARTED else null
        running()
        if (kept == null) receiver?.acceptFile(clock())
        return true
    }

    /** One answer for the offered file and those the board says follow it: each becomes a new document in [f]. */
    fun saveAllIn(f: TransferFolder): Boolean {
        val now = file
        if (!wantsSink || now == null || now.tooLarge) return false
        folder = f
        folderFiles = if (now.filesAfter > 0) now.filesAfter + 1 else UNCOUNTED_BATCH
        folderBytes = maxSize
        return saveInFolder(now)
    }

    private fun saveInFolder(f: TransferState.File): Boolean {
        val into = folder ?: return false
        if (f.tooLarge || folderFiles <= 0 || (f.size ?: 1) > folderBytes) {
            folder = null
            return false
        }
        val s = try {
            into.create(f.name)
        } catch (e: IOException) {
            folder = null
            notice(TransferNotice.CANNOT_OPEN)
            return false
        }
        if (saveTo(s, resume = f.keptBytes != null)) {
            folderFiles--
            return true
        }
        s.discard()
        folder = null
        return false
    }

    private fun notice(n: TransferNotice) {
        val f = file ?: return
        file = f.copy(notice = n).also(show)
    }

    fun skipFile() {
        if (!wantsSink) return
        if (file?.canSkip != true) return
        file = null
        skipped++
        show(TransferState.Waiting)
        receiver?.skipFile(clock())
    }

    /** The person picked a file for the board. */
    fun upload(source: TransferSource): Boolean = upload(listOf(source))

    /** The person picked files for the board that is waiting for a ZMODEM upload. They go in one session. */
    fun upload(sources: List<TransferSource>): Boolean {
        if (phase != Phase.TERMINAL || offer?.upload != true || sources.isEmpty()) return false
        if (!beginUpload(sources)) return true
        sender = ZmodemSender(uploads, send, sending, maxSize).also { it.start(capabilities, clock()) }
        return true
    }

    /** The person chose [protocol] and picked files. XMODEM takes one. False as for [receiveYmodem]. */
    fun uploadWith(protocol: ManualProtocol, sources: List<TransferSource>): Boolean {
        val batch = protocol == ManualProtocol.YMODEM
        if (!startsByHand() || sources.isEmpty() || (!batch && sources.size > 1)) return false
        if (!beginUpload(sources)) return true
        frameFor(Wire.Framing.FILE)
        show(TransferState.Waiting)
        sender = XmodemSender(uploads, batch, large = protocol != ManualProtocol.XMODEM, sending, maxSize, ::lineTrouble)
            .also { it.start(clock()) }
        return true
    }

    /** False when a file is over the limit: nothing of the batch is sent then. */
    private fun beginUpload(sources: List<TransferSource>): Boolean {
        begin(Phase.SEND)
        val names = TransferName.distinct(sources.map { TransferName.clean(it.name) })
        uploads = sources.mapIndexed { i, s -> UploadFile(names[i], s.size, s::open) }
        val big = uploads.firstOrNull { (it.size ?: 0) > maxSize } ?: return true
        name = big.name
        end(TransferFault.TOO_LARGE)
        return false
    }

    fun cancel() {
        if (phase == Phase.RECEIVE || phase == Phase.SEND) end(TransferFault.CANCELLED_HERE)
    }

    private fun begin(p: Phase) {
        undecided?.abandon()
        undecided = null
        offer = null
        phase = p
        files = 0
        skipped = 0
        filler = 0
        moving = false
        note = null
        name = ""
        total = null
        uploads = emptyList()
        uploading = 0
        earlierBytes = 0
        filesAfter = 0
        bytesLeft = null
        folder = null
        key = null
    }

    // ---- time and output ----

    fun tick() {
        val now = clock()
        when (phase) {
            Phase.TERMINAL -> {}
            Phase.RECEIVE -> {
                restoreSome()
                receiver?.tick(now)
            }
            Phase.SEND -> sender?.tick(now)
            Phase.TAIL -> if (now - drainSince >= TAIL_MS) { tail.stop(); endTail() }
            Phase.DRAIN -> if (now - lastByteAt >= DRAIN_QUIET_MS || now - drainSince >= DRAIN_MAX_MS) endDrain()
        }
    }

    fun nextBlock(): ByteArray? = if (phase == Phase.SEND) sender?.nextBlock(clock()) else null

    private fun running() {
        moving = true
        beganAt = clock()
        beganBytes = 0
        shownAt = beganAt
        show(runningState(0, 0))
    }

    private fun runningState(done: Long, rate: Long) =
        TransferState.Running(name, phase == Phase.SEND, done, total, rate, batch(), note)

    /** Null for a single file. A board's own counts are shown but nothing depends on them. */
    private fun batch(): TransferState.Batch? {
        if (phase == Phase.SEND) {
            if (uploads.size < 2) return null
            val sizes = uploads.map { it.size }
            val all = if (null in sizes) null else sizes.sumOf { it!! }
            return TransferState.Batch(uploading + 1, uploads.size, sizes.take(uploading).sumOf { it ?: 0 }, all)
        }
        val before = files + skipped
        val count = before + 1 + filesAfter
        if (count < 2) return null
        val left = bytesLeft?.takeIf { it >= (total ?: 0) && it <= Long.MAX_VALUE / 2 }
        return TransferState.Batch(before + 1, count, earlierBytes, left?.let { earlierBytes + it })
    }

    /** At most a few updates a second, however fast the bytes come. */
    private fun progress() {
        val now = clock()
        if (now - shownAt < SHOW_MS || !moving || restore != null) return
        val s = sender
        val done = if (phase == Phase.SEND) s?.confirmed else receiver?.received
        if (done == null) return
        shownAt = now
        val from = if (phase == Phase.SEND) s?.startedAt ?: 0 else beganBytes
        show(runningState(done, (done - from).coerceAtLeast(0) * 1000 / maxOf(1, now - beganAt)))
    }

    // ---- going on with a broken download ----

    /** The kept part on its way into the new document, with the CRCs the board's answer is compared with. */
    private class Restore(val from: Partial) {
        val size = from.length
        var input: InputStream? = null
        var done = 0L
        val crc = CRC32()
        var allButLast = 0L
        var last = 0
        var asked = false
    }

    /**
     * Copies the next piece of the kept part, all but its last byte. When it is done the board is asked for its own
     * CRC of that many bytes; [prefixChecked] has the answer. Without a matching one the download starts over: a file
     * that changed on the board must not get the head of its older self.
     */
    private fun restoreSome() {
        val r = restore ?: return
        if (r.asked) return
        val buf = ByteArray(RESTORE_PIECE)
        val n = try {
            val s = r.input ?: r.from.input().also { r.input = it }
            var n = 0
            val want = minOf(buf.size.toLong(), r.size - 1 - r.done).toInt()
            while (n < want) {
                val k = s.read(buf, n, want - n)
                if (k < 0) throw IOException("shorter than it was")
                n += k
            }
            if (r.done + n == r.size - 1) r.last = s.read().also { if (it < 0) throw IOException("shorter than it was") }
            n
        } catch (e: IOException) {
            return startOver()
        }
        try {
            if (n > 0) (sink ?: throw IOException("no document")).write(buf, n)
        } catch (e: IOException) {
            return end(TransferFault.STORAGE)
        }
        r.crc.update(buf, 0, n)
        r.done += n
        if (r.done < r.size - 1) return
        r.allButLast = r.crc.value
        r.crc.update(r.last)
        r.asked = true
        (receiver as? ZmodemReceiver)?.checkPrefix(r.size, clock())
    }

    private fun prefixChecked(crc: Long?) {
        val r = restore ?: return
        // Some senders, in the line of the first rz, leave out the last byte of what they were asked about.
        val good = when (crc) {
            null -> return startOver()
            r.crc.value -> r.size
            r.allButLast -> r.size - 1
            else -> return startOver()
        }
        if (good == 0L) return startOver()
        if (good < r.size) {
            try {
                r.from.truncate(good)
            } catch (e: IOException) {
                return startOver()
            }
        } else {
            try {
                (sink ?: throw IOException("no document")).write(byteArrayOf(r.last.toByte()), 1)
            } catch (e: IOException) {
                return end(TransferFault.STORAGE)
            }
        }
        closeRestore()
        note = TransferNote.CONTINUED
        beganAt = clock()
        beganBytes = good
        shownAt = beganAt
        show(runningState(good, 0))
        (receiver as? ZmodemReceiver)?.resumeAt(good, clock())
    }

    private fun startOver() {
        closeRestore()
        copy?.delete()
        copy = null
        try {
            (sink ?: throw IOException("no document")).open()
        } catch (e: IOException) {
            return end(TransferFault.STORAGE)
        }
        copy = key?.let { partials?.start(it) }
        note = TransferNote.RESTARTED
        running()
        // Before the board was asked, or after: only one of the two applies, and the other does nothing.
        receiver?.acceptFile(clock())
        (receiver as? ZmodemReceiver)?.resumeAt(0, clock())
    }

    private fun closeRestore() {
        try {
            restore?.input?.close()
        } catch (ignored: IOException) {
        }
        restore = null
    }

    /** "Keep" on what is left of a broken download. */
    fun keepPartial() {
        val p = undecided ?: return
        undecided = null
        val e = lastEnd ?: return
        if (p.keep()) show(null) else show(e.copy(keep = null, keepFailed = true))
    }

    /** "Delete" on the same question. */
    fun deletePartial() {
        undecided?.delete()
        undecided = null
        show(null)
    }

    /** The question can no longer be answered: the session is gone. */
    fun abandonPartial() {
        undecided?.abandon()
        undecided = null
    }

    // ---- what the protocol reports ----

    private val receiving = object : ReceiveHost {
        override fun offered(file: OfferedFile) {
            val zmodem = receiver is ZmodemReceiver
            val size = file.size
            val k = if (zmodem && size != null && size > 0) PartialKey(file.rawName, size, file.stamp) else null
            key = k
            filesAfter = file.filesAfter
            bytesLeft = file.bytesLeft
            val f = TransferState.File(
                TransferName.clean(file.rawName), size, file.filesAfter, tooLarge = (size ?: 0) > maxSize, notice = null,
                keptBytes = k?.let { partials?.find(it) }, canSkip = zmodem,
            )
            this@FileTransfer.file = f
            if (folder != null && saveInFolder(f)) return
            show(this@FileTransfer.file)
        }

        override fun begun() {
            try {
                (sink ?: throw IOException("no document")).open()
            } catch (e: IOException) {
                return end(TransferFault.STORAGE)
            }
            running()
        }

        override fun prefixChecked(crc: Long?) = this@FileTransfer.prefixChecked(crc)

        override fun write(buf: ByteArray, len: Int) {
            (sink ?: throw IOException("no document")).write(buf, len)
            try {
                copy?.write(buf, len)
            } catch (e: IOException) {
                // The copy is a convenience. The download itself goes on without it.
                copy?.abandon()
                copy = null
            }
        }

        override fun fileDone(): Boolean {
            try {
                (sink ?: return false).commit()
            } catch (e: IOException) {
                return false
            }
            sink = null
            copy?.delete()
            copy = null
            files++
            val r = receiver
            if (r != null) {
                earlierBytes += r.received
                folderBytes -= r.received
            }
            if (r is XmodemReceiver) filler = maxOf(filler, r.filler)
            note = null
            moving = false
            show(TransferState.Waiting)
            return true
        }

        override fun sessionDone() = finished(if (receiver is ZmodemReceiver) ZmodemTail(signOff = true) else null)
        override fun failed(fault: TransferFault) = end(fault)
    }

    private val sending = object : SendHost {
        override fun fileStarted(index: Int) {
            uploading = index
            name = uploads[index].name
            total = uploads[index].size
            running()
        }

        override fun dropBlocks() = this@FileTransfer.dropBlocks()
        override fun fileDone() {
            files++
            val s = sender
            // Where the size went along, the board leaves the filler out by itself.
            if (s is XmodemSender && (!s.sendsSizes || total == null)) filler = maxOf(filler, s.filler)
        }

        override fun fileSkipped() { skipped++ }
        override fun sessionDone() = finished(if (sender is ZmodemSender) ZmodemTail(signOff = false) else null)
        override fun failed(fault: TransferFault) = end(fault)
    }

    /** [t] is null when nothing of the protocol follows and the next byte is the terminal's. */
    private fun finished(t: ZmodemTail?) {
        val upload = phase == Phase.SEND
        show(
            TransferState.Ended(
                upload, name.takeIf { files > 0 }, files, null, TransferState.Partial.NONE,
                skipped = if (upload) skipped else 0, filler = filler,
            ),
        )
        clear()
        if (t == null) {
            phase = Phase.TERMINAL
            return
        }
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
        // A step that failed inside an engine's own callback has been settled already when the engine reports it too.
        if (phase != Phase.RECEIVE && phase != Phase.SEND) return
        val upload = phase == Phase.SEND
        val s = sink
        val partial = when {
            s == null -> TransferState.Partial.NONE
            s.discard() -> if (moving) TransferState.Partial.REMOVED else TransferState.Partial.NONE
            else -> TransferState.Partial.LEFT_BEHIND
        }
        val left = copy
        copy = null
        val keep = left != null && left.length > 0 && fault in WORTH_KEEPING
        if (keep) undecided = left else left?.delete()
        ended = TransferState.Ended(
            upload, name.ifEmpty { null }, files, fault, partial,
            skipped = if (upload) skipped else 0, keep = if (keep) left.length else null,
        )
        lastEnd = ended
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
    private var lastEnd: TransferState.Ended? = null

    private fun clear() {
        sender?.close()
        sender = null
        receiver = null
        sink = null
        file = null
        folder = null
        closeRestore()
        frameFor(Wire.Framing.TERMINAL)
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

        /** Files one folder choice covers when the board does not say how many there are. */
        const val UNCOUNTED_BATCH = 10
        private val FILE_FRAMINGS = listOf(Wire.Framing.FILE, Wire.Framing.KEEP_NUL, Wire.Framing.RAW)
        private const val RESTORE_PIECE = 2 shl 20

        /** After these the part that arrived is good. After the others the board said things that do not fit together. */
        private val WORTH_KEEPING = setOf(
            TransferFault.CANCELLED_HERE, TransferFault.CANCELLED_BY_BOARD, TransferFault.CONNECTION_LOST, TransferFault.NO_ANSWER,
            TransferFault.TOO_MANY_ERRORS, TransferFault.ENDED_EARLY, TransferFault.STORAGE,
        )
        private const val KEEP_TEXT = 8192
        private const val MIN_TEXT = 8
    }
}
