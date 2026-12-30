package com.barelybooting.rip.ui

/**
 * rc7 rules for the session controls, pure so the JVM tests can drive them (SessionControlsTest).
 */
internal object SessionControls {
    /** Where the terminal's controls go: a side rail, one row under the terminal, or the portrait stack. */
    enum class Panel { RAIL, ONE_ROW, STACK }

    /**
     * A window wide enough, and wider than tall, takes the rail. A device in [landscape] too narrow for it (small
     * phone, split screen) gets the session bar and the keys on one row, leaving the height to the terminal.
     * [landscape] is the device's orientation, not the window's shape: a portrait window with the keyboard up can be
     * wider than tall, and portrait must not change.
     */
    fun panel(width: Float, height: Float, landscape: Boolean): Panel = when {
        width >= WIDE_MIN_WIDTH && width > height -> Panel.RAIL
        landscape -> Panel.ONE_ROW
        else -> Panel.STACK
    }

    /** dp: the width at which the controls move to the side rail. */
    const val WIDE_MIN_WIDTH = 560f

    /**
     * Whether ending the session asks first (Disconnect button and Back). Only a live connection to a BBS asks: a
     * session that already ended or failed (network loss is shown as a state, not confirmed), a connection attempt
     * still in progress (so a hung connect can be abandoned at once) and the offline demo leave straight away.
     */
    fun confirmsDisconnect(status: String): Boolean = status.startsWith("Connected ·")
    /**
     * Height of the terminal slot for a view [width] wide: the screen's own shape (4:3 for one screen, twice as tall
     * for picture plus text), so the picture is aspect-fitted and the space below it goes to the controls instead
     * of a black band. The layout still clamps it to the height that is left.
     */
    fun slotHeight(width: Float, mode: ScreenMode, cols: Int = 80, rows: Int = 25): Float =
        width / ScreenLayout.slotAspect(mode, cols, rows)

    /**
     * 0.9.0 fix: the portrait slot keeps the tallest height it has had in this session at this width. A RIP stream
     * resets its scene (RIP_RESET_WINDOWS) before every new screen; until the scene is drawn again the screen mode
     * falls back to TEXT, and a slot that followed the mode moved the controls up and down under the user's finger
     * (diagnosis run diag-46a80ea: Instant read at y 1844, panel at y 887 ten seconds later; the tap landed on the
     * composer and raised the keyboard). Held this way the controls move at most when the screen first gets taller.
     */
    class SlotHold {
        private var held = 0f
        fun hold(slot: Float): Float {
            if (slot > held) held = slot
            return held
        }
    }

    /**
     * 0.9.0 fix: smallest key-label size, in sp, for a system [fontScale]. Up to 1.3 it is 9 sp. Above that the sp
     * floor shrinks so the drawn floor stays at 9 x 1.3 = 11.7 sp of scale-1.0 text: still larger than at 1.3, and
     * the label fits instead of being cut (final round on 24ed467, font scale 2.0, narrow: 'Space' and 'Home'
     * overflowed their 123 px keys at the old fixed 9 sp floor).
     */
    fun keyLabelMinSp(fontScale: Float): Float = if (fontScale <= 1.3f) 9f else 9f * 1.3f / fontScale

    /**
     * 1.0: what the narrow session bar shows for a live session, the board's [name] (its address when it has none) and
     * whether the line is encrypted. Every other status is shown as it is. TalkBack and the dialog keep the full text.
     */
    fun shortStatus(status: String, name: String?): String {
        val parts = status.split(" · ")
        if (!confirmsDisconnect(status) || parts.size < 3) return status
        return (name?.takeIf { it.isNotBlank() } ?: parts[1]) + " · " + parts.last()
    }

    /** Label of the Ctrl key: says plainly when the one-shot latch is on. */
    fun ctrlLabel(armed: Boolean): String = if (armed) CTRL_ON_LABEL else "Ctrl"

    const val CTRL_ON_LABEL = "CTRL ON"

    /**
     * 0.9.0: the label of the end-session button. "Disconnect" only while there is a live session to end; "Cancel"
     * while a connection is still being made; "Close" once the session has ended or failed, or for the offline demo,
     * where the button only returns to the BBS list (rc7 still read "Disconnect" after "Remote disconnected").
     */
    fun endButtonLabel(status: String): String = when {
        confirmsDisconnect(status) -> "Disconnect"
        status.startsWith("Connecting") || status.startsWith("Dialing") -> "Cancel"
        else -> "Close"
    }

    /**
     * 0.9.0 portrait layout. Child heights [sizes] in a column [total] high, placed top-down. With the keyboard
     * hidden every child follows the one before, so the key bar sits right under the session controls (rc7 left a
     * large gap between them on the owner's phone). With the keyboard shown the last [anchored] children are placed
     * against the bottom, right above the keyboard, and any spare height is left above them.
     * Positions are written into [out]. Children never overlap: if they do not fit, they simply follow each other.
     */
    fun stack(total: Int, sizes: IntArray, anchored: Int, keyboardShown: Boolean, out: IntArray) {
        var y = 0
        val firstAnchored = if (keyboardShown) (sizes.size - anchored).coerceIn(0, sizes.size) else sizes.size
        for (i in sizes.indices) {
            if (i == firstAnchored) {
                val rest = (i until sizes.size).sumOf { sizes[it] }
                y = maxOf(y, total - rest)
            }
            out[i] = y
            y += sizes[i]
        }
    }
}
