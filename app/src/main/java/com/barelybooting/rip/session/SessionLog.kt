package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.Ansi
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** What a session file holds. */
enum class LogForm(val extension: String) { TEXT("txt"), ANSI("ans") }

/** Why saving stopped without being asked to. */
enum class LogFault { LIMIT, STORAGE, TOO_SLOW, NO_SESSION }

/** What the person sees. Null in the flow means nothing was saved in this session. */
sealed interface LogState {
    /** [paused]: a password question or a hidden entry, see [SecretGate]. [finishing]: stopped, last bytes on their way. */
    data class Saving(val bytes: Long, val paused: Boolean, val finishing: Boolean = false) : LogState

    /** [fault] null: whole up to the moment it ended. */
    data class Ended(val bytes: Long, val fault: LogFault?) : LogState
}

/**
 * Turns the bytes that reach the text screen into plain text: no colours or escape sequences, one line for each line
 * the board draws. A jump to another row starts a new line and a move to the right becomes spaces, so a menu drawn
 * with cursor positions stays readable. It is a reading copy, not a picture of the screen.
 */
class PlainText(private val charset: Charset, private val sixel: Boolean = false) {
    private var state = 0
    private val seq = StringBuilder()
    private val line = StringBuilder()
    private var returned = false
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    private val pending = ByteBuffer.allocate(8)
    private val decoded = CharBuffer.allocate(8)

    private val done = StringBuilder()

    fun accept(b: Int) {
        when (state) {
            GROUND -> ground(b)
            ESCAPE -> state = when (b) {
                '['.code -> { seq.setLength(0); CSI }
                'P'.code -> { seq.setLength(0); if (sixel) STRING_HEAD else STRING }
                ']'.code, '_'.code, '^'.code -> STRING
                else -> GROUND
            }
            CSI -> when {
                b in 64..126 -> { state = GROUND; csi(b.toChar()) }
                b == 27 -> state = ESCAPE
                seq.length < 96 -> seq.append(b.toChar())
                else -> state = GROUND
            }
            STRING -> if (b == 7) state = GROUND else if (b == 27) state = STRING_ESCAPE
            STRING_ESCAPE -> state = if (b == 92) GROUND else STRING
            // Sixel mode only, as the grid reads it: ESC P, numbers and "q" begin a picture.
            STRING_HEAD -> when {
                b == 27 -> state = STRING_ESCAPE
                b == 'q'.code -> state = PICTURE
                (b in 48..57 || b == ';'.code) && seq.length < 32 -> seq.append(b.toChar())
                else -> state = STRING
            }
            // CAN, SUB or any escape sequence ends a picture.
            PICTURE -> if (b == 24 || b == 26) state = GROUND else if (b == 27) state = ESCAPE
        }
    }

    private fun ground(b: Int) {
        when {
            b == 27 -> state = ESCAPE
            b == 10 -> newLine()
            b == 13 -> returned = true
            b == 12 -> breakLine()
            b == 8 -> if (line.isNotEmpty()) line.setLength(line.length - 1)
            b == 9 -> printed(" ")
            b < 32 || b == 127 -> {}
            charset == Charset.UTF_8 -> utf8(b)
            else -> printed(Ansi.CP[b].toString())
        }
    }

    private fun utf8(b: Int) {
        pending.put(b.toByte())
        pending.flip()
        decoder.decode(pending, decoded, false)
        pending.compact()
        decoded.flip()
        if (decoded.hasRemaining()) printed(decoded.toString())
        decoded.clear()
    }

    private fun printed(s: String) {
        // CR without LF: the board writes over the line. Both versions are kept, one below the other.
        if (returned) breakLine()
        line.append(s)
        if (line.length >= MAX_LINE) newLine()
    }

    private fun csi(command: Char) {
        when (command) {
            'C' -> printed(" ".repeat((seq.split(';').first().toIntOrNull() ?: 1).coerceIn(1, 132)))
            'H', 'f', 'A', 'B', 'd', 'J', 'u' -> breakLine()
        }
    }

    private fun newLine() {
        done.append(line.trimEnd()).append('\n')
        line.setLength(0)
        returned = false
    }

    /** Ends the line only when it has something on it, so cursor moves alone add no empty lines. */
    private fun breakLine() {
        if (line.isNotBlank()) newLine() else line.setLength(0)
        returned = false
    }

    /** A line of RIPley's own where bytes were left out, so what follows starts afresh. */
    fun note(s: String) {
        breakLine()
        state = GROUND
        pending.clear()
        decoder.reset()
        done.append(s).append('\n')
    }

    /** The lines finished since the last call. */
    fun take(): String = done.toString().also { done.setLength(0) }

    /** The rest, when saving ends. */
    fun finish(): String {
        breakLine()
        return take()
    }

    private companion object {
        const val GROUND = 0
        const val ESCAPE = 1
        const val CSI = 2
        const val STRING = 3
        const val STRING_ESCAPE = 4
        const val STRING_HEAD = 5
        const val PICTURE = 6
        const val MAX_LINE = 1024
    }
}

/**
 * Saves what the board sends to one document the user chose, until it is stopped, the session ends, the size limit is
 * reached or the document cannot be written. Nothing typed is ever given to it: its only two inputs are the bytes on
 * their way to the terminal ([fromBoard]) and to the text screen ([textFromBoard]), and both pass the [SecretGate].
 * File transfers never reach the terminal, so they are not in it either.
 *
 * The network thread only puts bytes in a bounded queue; a thread of this object does the writing. If the storage
 * cannot keep up the log ends, never the session.
 */
class SessionLog(
    private val sink: TransferSink,
    private val form: LogForm,
    charset: Charset,
    private val gate: SecretGate,
    private val show: (LogState) -> Unit,
    private val maxBytes: Long = MAX_BYTES,
    queued: Int = QUEUED,
    sixel: Boolean = false,
) {
    private val queue = ArrayBlockingQueue<ByteArray>(queued)
    private val plain = PlainText(charset, sixel)
    private val raw = ByteArrayOutputStream()
    private var taken = 0L
    private var gap = false

    @Volatile private var fault: LogFault? = null
    @Volatile private var closing = false
    private val lock = Any()
    private var state: LogState = LogState.Saving(0, !gate.open)

    fun start() {
        show(state)
        Thread(::writeAll, "bbs-session-file").apply { isDaemon = true }.start()
    }

    /** One byte on its way to the terminal, for the ANSI form. Call before the terminal gets it. */
    @Synchronized
    fun fromBoard(b: Int) {
        if (closing || form != LogForm.ANSI) return
        if (gate.open) raw.write(b)
    }

    /** One byte on its way to the text screen, for the plain form. Call before the screen gets it. */
    @Synchronized
    fun textFromBoard(b: Int) {
        if (closing || form != LogForm.TEXT) return
        if (gate.open) {
            if (gap) plain.note(NOT_SAVED)
            gap = false
            plain.accept(b)
        } else {
            gap = true
        }
    }

    /** The received block is through: hand what may be kept to the writer. Never waits. */
    @Synchronized
    fun settle() {
        if (closing) return
        val out = if (form == LogForm.ANSI) raw.toByteArray().also { raw.reset() } else plain.take().toByteArray(Charsets.UTF_8)
        offer(out)
        update { if (it is LogState.Saving) it.copy(paused = !gate.open) else it }
    }

    /** Ends saving. The file keeps everything taken so far. */
    @Synchronized
    fun stop() {
        if (closing) return
        val out = if (form == LogForm.ANSI) raw.toByteArray() else plain.finish().toByteArray(Charsets.UTF_8)
        offer(out)
        closing = true
        update { if (it is LogState.Saving) it.copy(finishing = true) else it }
    }

    private fun offer(out: ByteArray) {
        if (out.isEmpty()) return
        val room = maxBytes - taken
        val fits = if (out.size <= room) out else cut(out, room.toInt())
        if (fits.isNotEmpty() && !queue.offer(fits)) return end(LogFault.TOO_SLOW)
        taken += fits.size
        if (fits.size < out.size) end(LogFault.LIMIT)
    }

    /** At most [n] bytes, for text without half a UTF-8 character at the end. */
    private fun cut(out: ByteArray, n: Int): ByteArray {
        var end = n
        if (form == LogForm.TEXT) while (end > 0 && out[end].toInt() and 0xC0 == 0x80) end--
        return out.copyOf(end)
    }

    private fun end(f: LogFault) {
        if (fault == null) fault = f
        closing = true
        // Said at once: a storage provider that hangs must not leave "saving" on the screen.
        update { LogState.Ended(if (it is LogState.Saving) it.bytes else 0, fault) }
    }

    private fun writeAll() {
        var written = 0L
        var opened = false
        try {
            sink.open()
            opened = true
            while (true) {
                // Read before the queue: once it is set nothing more is queued, so an empty queue then means done.
                val last = closing
                val b = queue.poll(POLL_MS, TimeUnit.MILLISECONDS)
                if (b == null) {
                    if (last) break else continue
                }
                sink.write(b, b.size)
                written += b.size
                val now = written
                update { if (it is LogState.Saving) it.copy(bytes = now) else it }
            }
            sink.commit()
        } catch (e: IOException) {
            end(LogFault.STORAGE)
            queue.clear()
            // A document that never opened is empty and of no use. One that broke off keeps what it got.
            if (!opened) sink.discard() else runCatching { sink.commit() }
        }
        update { LogState.Ended(written, fault) }
    }

    private fun update(change: (LogState) -> LogState) {
        synchronized(lock) {
            val next = change(state)
            if (next == state) return
            state = next
            show(next)
        }
    }

    companion object {
        /** Many evenings of text, and still small enough to open on a phone. */
        const val MAX_BYTES = 20L * 1024 * 1024

        /** Received blocks waiting for the storage, each at most a network read. */
        const val QUEUED = 512
        const val NOT_SAVED = "[Not saved: password entry]"
        private const val POLL_MS = 200L
    }
}

/**
 * Where a session's received bytes pass the [SecretGate] and, while the user is saving, the [SessionLog]. One for each
 * connection; the caller holds the lock that guards the terminal.
 */
class SessionTap(clock: () -> Long) {
    val gate = SecretGate(clock)

    @Volatile var log: SessionLog? = null

    /** A byte on its way to the terminal, RIP commands included. */
    fun board(b: Int) {
        log?.fromBoard(b)
    }

    /** A byte for the text screen: passes it on to [screen], then looks at what the screen shows. */
    fun text(b: Int, screen: Ansi) {
        val l = log
        l?.textFromBoard(b)
        screen.accept(b)
        if (b == 10 || b == 13) gate.lineEnd()
        // Byte by byte only while saving: a question and the echo after it can be in the same received block.
        if (l != null) look(screen)
    }

    /** A received block is through. */
    fun settle(screen: Ansi?) {
        if (screen != null) look(screen)
        log?.settle()
    }

    private fun look(screen: Ansi) = gate.screen(PasswordPrompt.detect(screen.chars, screen.cols, screen.y))
}
