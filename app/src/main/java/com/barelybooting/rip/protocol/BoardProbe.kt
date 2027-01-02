package com.barelybooting.rip.protocol

import com.barelybooting.rip.rip2.Rip2Parser
import com.barelybooting.rip.session.GraphicsMode
import java.nio.charset.StandardCharsets

/** What a board showed before anyone logged in. Evidence only: it may offer more later. */
data class BoardSeen(
    /** It sent the RIP query, or RIP lines. */
    val rip: Boolean = false,
    /** It sent commands that only RIP 2.0 has. */
    val ripTwo: Boolean = false,
    val color: Boolean = false,
    val sixel: Boolean = false,
    val text: Text = Text.PLAIN,
) {
    /** PLAIN: no byte above 127, so nothing tells the two encodings apart. */
    enum class Text { PLAIN, CLASSIC, UTF_8 }
}

/**
 * Finds out which display modes a board uses from the bytes it sends, in pieces of any size. [reply] gets the
 * automatic answers a session would give (RIP version, cursor position, device attributes) and nothing else.
 */
class BoardProbe(reply: (ByteArray) -> Unit = {}) {
    private enum class At { TEXT, ESC, CSI, DCS }

    private var at = At.TEXT
    private var params = ""
    private var asksRip = false
    private var sendsRip = false
    private var ripTwo = false
    private var color = false
    private var sixel = false
    private var wide = false
    private var broken = false

    private val utf8 = Utf8Decoder()
    private val commands = Rip2Parser()
    private val grid = Ansi(sixel = true) { reply(it.toByteArray(StandardCharsets.US_ASCII)) }
    private val mux = RipMux(GraphicsMode.RIP_20.probe, ::plain, ::ripLine, { asksRip = true; reply(it) })

    fun accept(b: Int) = mux.accept(b)

    /** Ends the stream. */
    fun finish(): BoardSeen {
        mux.finish()
        command(13) // a last RIP line may have no end yet
        val text = when {
            broken -> BoardSeen.Text.CLASSIC
            wide -> BoardSeen.Text.UTF_8
            else -> BoardSeen.Text.PLAIN
        }
        return BoardSeen(asksRip || sendsRip, ripTwo, color, sixel, text)
    }

    private fun ripLine(b: ByteArray) {
        if (b[0].toInt() == '!'.code) sendsRip = true
        b.forEach { command(it.toInt()) }
    }

    private fun command(b: Int) {
        val c = commands.accept(b) ?: return
        if (c.level == "2" && c.type in LEVEL_2 || c.level.isEmpty() && c.type in ONLY_2) ripTwo = true
    }

    private fun plain(b: Int) {
        grid.accept(b)
        utf8.feed(b) { if (it == Utf8Decoder.REPLACEMENT) broken = true else if (it > 127) wide = true }
        val c = b.toChar()
        at = when {
            b == 27 -> At.ESC
            at == At.ESC && c == '[' -> At.CSI.also { params = "" }
            at == At.ESC && c == 'P' -> At.DCS
            (at == At.CSI || at == At.DCS) && (c in '0'..'9' || c == ';' || c == ':') -> at.also { if (params.length < 8) params += c }
            else -> {
                if (at == At.CSI && c == 'm') color = true
                if (at == At.DCS && c == 'q') sixel = true
                // The size of a character in pixels: only a board that draws pictures asks for it.
                if (at == At.CSI && c == 't' && params == "16") sixel = true
                At.TEXT
            }
        }
    }

    private companion object {
        /** Level 2 is new in RIP 2.0. */
        const val LEVEL_2 = "PspCATBYE"

        /** Level 0 commands that 1.54 does not have: header, number base, coordinate size, world frame, direct colors. */
        const val ONLY_2 = "hJnfDdM"
    }
}
