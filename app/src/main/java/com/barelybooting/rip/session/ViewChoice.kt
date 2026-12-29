package com.barelybooting.rip.session

/**
 * The RIP / ANSI choice of one call. RIP is the automatic view: what is shown follows the board (ScreenLayout), so
 * going to ANSI and back leaves nothing behind.
 */
data class ViewChoice(val forceText: Boolean = false) {
    /** The other side of the RIP / ANSI switch. */
    fun toggled() = ViewChoice(!forceText)
}
