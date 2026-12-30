package com.barelybooting.rip.session

/** RIP graphics mode chosen on the connect screen. */
enum class GraphicsMode(val label: String, val probe: String) {
    RIP_154("RIP 1.54 compatibility (default)", "RIPSCRIP015410"),
    RIP_20("RIP 2.0", "RIPSCRIP020000"),
    ANSI_ONLY("ANSI only", ""),

    /** Last, because ProfileStore keeps the position. Vendor 9 is ours: no original program is known to send it. */
    RIP_20X("RIP 2.0 with extras (unofficial)", "RIPSCRIP020091"),

    /** Text with pictures in it. Such a board is not offered RIP: the two would compete for the screen. */
    SIXEL("ANSI with Sixel pictures", "");

    /** Drawn by the 2.0 engine, not by RIPlib. */
    val ripTwo: Boolean get() = this == RIP_20 || this == RIP_20X

    /** The text grid is the whole screen; there is no RIP picture. */
    val textOnly: Boolean get() = this == ANSI_ONLY || this == SIXEL

    companion object {
        /** The order on screen. */
        val choices = listOf(RIP_154, RIP_20, RIP_20X, SIXEL, ANSI_ONLY)
    }
}

/** Text grid of a session. It is told to the board (Telnet NAWS, SSH pty) and fixed while connected. */
enum class TermSize(val cols: Int, val rows: Int) {
    S80X25(80, 25), S80X50(80, 50), S132X25(132, 25), S132X50(132, 50);

    val label: String get() = "$cols x $rows"

    /**
     * RIP draws its text in a window on a 640x350 picture made for 80x25, so a RIP session always has that grid: the
     * board is never told a size its own pictures cannot show. The other sizes are for the text modes.
     */
    fun allowedWith(graphics: GraphicsMode): TermSize = if (graphics.textOnly) this else S80X25
}

/** How a board's text bytes are read and typed text is sent. */
enum class Charset(val label: String) {
    CP437("Classic BBS (CP437)"),
    UTF_8("UTF-8"),
}

/** Saved connection fields. The password is never saved. */
data class Profile(
    val host: String,
    val port: String,
    val user: String,
    val ssh: Boolean,
    val graphics: GraphicsMode,
    /** #11: log in to SSH with the app's own key. A choice only; the key is in SshKeyVault. */
    val appIdentity: Boolean = false,
    val size: TermSize = TermSize.S80X25,
    val charset: Charset = Charset.CP437,
) {
    /** The grid this connection really uses. See [TermSize.allowedWith]. */
    val grid: TermSize get() = size.allowedWith(graphics)
}
