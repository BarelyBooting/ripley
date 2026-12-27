package com.barelybooting.rip.session

/** RIP graphics mode chosen on the connect screen. */
enum class GraphicsMode(val label: String, val probe: String) {
    RIP_154("RIP 1.54 compatibility (default)", "RIPSCRIP015410"),
    RIP_20("RIP 2.0 experimental", "RIPSCRIP020000"),
    ANSI_ONLY("ANSI only", ""),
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
)
