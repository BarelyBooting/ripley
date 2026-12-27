package com.barelybooting.rip.session

/** RIP graphics mode chosen on the connect screen. */
enum class GraphicsMode(val label: String, val probe: String) {
    RIP_154("RIP 1.54 compatibility (default)", "RIPSCRIP015410"),
    RIP_20("RIP 2.0 experimental", "RIPSCRIP020000"),
    ANSI_ONLY("ANSI only", ""),
}

/** Text grid of a session. It is told to the board (Telnet NAWS, SSH pty) and fixed while connected. */
enum class TermSize(val cols: Int, val rows: Int) {
    S80X25(80, 25), S80X50(80, 50), S132X25(132, 25), S132X50(132, 50);

    val label: String get() = "$cols x $rows"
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
)
