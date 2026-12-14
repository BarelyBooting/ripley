package com.barelybooting.rip.protocol

/**
 * Counts the RIP commands that can change what a tap hits: RIP_RESET_WINDOWS (`*`, clears the mouse fields),
 * RIP_KILL_MOUSE_FIELDS (`1K`), RIP_MOUSE (`1M`) and RIP_BUTTON (`1U`) (RIPscrip 1.54). A tap is dropped only when
 * one of these arrived between the touch and its handling (SessionViewModel.tap), so a tap on a region that was
 * replaced under the finger is not sent, while drawing that changes no region no longer drops taps (0.9.0, owner
 * priority High: TouchWhileStreamingDeviceTest lost 8 to 10 taps in 10 while the BBS kept drawing).
 *
 * Fed the same chunks as the renderer, which may split a command anywhere, so the scanner keeps its state between
 * chunks. A backslash escapes the next byte (`\|` inside text is not a command start). When in doubt it counts:
 * a false count only drops a tap, as every RIP byte did before.
 */
class RipRegionWatch {
    @Volatile var revision = 0L
        private set
    private var escaped = false
    private var afterBar = false
    private var afterBarOne = false

    fun feed(bytes: ByteArray) {
        for (raw in bytes) {
            val c = raw.toInt() and 255
            if (afterBarOne) {
                afterBarOne = false
                if (c == 'K'.code || c == 'M'.code || c == 'U'.code) revision++
            } else if (afterBar) {
                afterBar = false
                if (c == '*'.code) {
                    revision++
                } else if (c == '1'.code) {
                    afterBarOne = true
                    continue
                }
            }
            if (escaped) {
                escaped = false
            } else if (c == '\\'.code) {
                escaped = true
            } else if (c == '|'.code) {
                afterBar = true
            }
        }
    }
}
