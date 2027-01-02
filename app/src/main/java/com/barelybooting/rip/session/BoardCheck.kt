package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.BoardProbe
import com.barelybooting.rip.protocol.BoardSeen
import com.barelybooting.rip.protocol.Wire
import com.barelybooting.rip.transport.endReason
import com.barelybooting.rip.transport.sanitizeStatus
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Timer
import kotlin.concurrent.schedule

sealed interface CheckReport {
    data class Seen(val seen: BoardSeen) : CheckReport

    /** The form says Telnet, but this is an SSH server. */
    data object SshPort : CheckReport

    /** The form says SSH, and an SSH server answers. */
    data object SshAnswers : CheckReport
    data class Failed(val why: String) : CheckReport
}

/**
 * One short call to a board, to see what it shows before login. It answers what a session answers by itself (Telnet
 * options and the terminal queries in [BoardProbe]) and sends nothing else: no key, no name. One use only.
 */
class BoardCheck(private val host: String, private val port: Int, private val ssh: Boolean, private val limits: Limits = Limits()) {
    class Limits(val connectMs: Int = 12_000, val quietMs: Int = 4_000, val hardMs: Long = 15_000, val maxBytes: Int = 64 * 1024)

    @Volatile private var socket: Socket? = null
    @Volatile private var cancelled = false
    @Volatile private var timeUp = false
    private var hungUp = false

    /** From any thread. [run] then ends at once, except in a name lookup; after one of those it does not connect. */
    fun cancel() {
        cancelled = true
        runCatching { socket?.close() }
    }

    /** Blocks. After [cancel] the report means nothing. */
    fun run(): CheckReport {
        val s = Socket()
        socket = s
        val timer = Timer("board-check", true)
        try {
            val address = InetSocketAddress(host, port)
            if (cancelled) return CheckReport.Failed("Canceled.")
            s.connect(address, limits.connectMs)
            s.tcpNoDelay = true
            // Closing is the one thing that also ends a write the board never reads.
            timer.schedule(limits.hardMs) {
                timeUp = true
                runCatching { s.close() }
            }
            return if (ssh) banner(s) else look(s)
        } catch (e: Exception) {
            return CheckReport.Failed(reason(e))
        } finally {
            timer.cancel()
            runCatching { s.shutdownOutput() }
            runCatching { s.close() }
        }
    }

    private fun look(s: Socket): CheckReport {
        var heard = false
        var replies = 0
        lateinit var wire: Wire
        val probe = BoardProbe { if (replies++ < MAX_REPLIES) wire.send(it) }
        wire = Wire(s.getOutputStream()) {
            heard = true
            probe.accept(it)
        }
        var at = 0
        var sshSoFar = true
        read(s, { heard }) { b ->
            if (at < SSH.length) sshSoFar = sshSoFar && b == SSH[at].code
            at++
            val isSsh = sshSoFar && at == SSH.length
            if (!isSsh) wire.accept(b)
            !isSsh
        }
        return when {
            sshSoFar && at == SSH.length -> CheckReport.SshPort
            heard -> CheckReport.Seen(probe.finish())
            else -> CheckReport.Failed(silent())
        }
    }

    private fun silent() = if (hungUp) HUNG_UP else SILENT

    /** An SSH server says "SSH-2.0-..." first, maybe after some other lines. Nothing is sent to it. */
    private fun banner(s: Socket): CheckReport {
        val line = StringBuilder()
        var heard = false
        var found = false
        read(s, { heard }) { b ->
            heard = true
            if (b == 10) {
                found = line.startsWith(SSH)
                line.setLength(0)
            } else if (line.length < 255) {
                line.append(b.toChar())
            }
            !found
        }
        return if (found) CheckReport.SshAnswers else CheckReport.Failed(if (heard) NOT_SSH else silent())
    }

    /** Hands over byte after byte until [take] returns false, the board goes quiet or hangs up, or a limit is reached. */
    private fun read(s: Socket, heard: () -> Boolean, take: (Int) -> Boolean) {
        val input = s.getInputStream()
        val buf = ByteArray(4096)
        var left = limits.maxBytes
        try {
            while (left > 0) {
                s.soTimeout = if (heard()) limits.quietMs else 0
                val n = input.read(buf, 0, minOf(buf.size, left))
                if (n < 0) {
                    hungUp = true
                    return
                }
                left -= n
                for (i in 0 until n) if (!take(buf[i].toInt() and 255)) return
            }
        } catch (e: IOException) {
            // Quiet, out of time, or the line dropped: what came before still counts.
            if (!heard() && !timeUp) throw e
        }
    }

    private fun reason(e: Exception): String {
        val raw = if (e is SocketTimeoutException) "timeout" else sanitizeStatus(endReason(e))
        val start = "Connection ended: "
        return StatusText.friendly(start + raw).removePrefix(start).removeSuffix(" ($raw)").replaceFirstChar(Char::uppercase)
    }

    companion object {
        /** More questions than any board needs; the rest stay unanswered. */
        const val MAX_REPLIES = 64
        const val SILENT = "Something answered, but it sent no text."
        const val HUNG_UP = "The board answered, then hung up without sending anything. It may be busy or down."
        const val NOT_SSH = "Something answered, but it is not an SSH server."
        private const val SSH = "SSH-"
    }
}
