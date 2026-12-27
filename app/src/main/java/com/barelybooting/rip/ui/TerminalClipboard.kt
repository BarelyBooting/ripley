package com.barelybooting.rip.ui

import android.content.ClipboardManager
import android.content.Context

/**
 * Paste into the terminal. The only code in the app that reads the clipboard, and it reads only when the user taps
 * Paste. ClosedSurfaceTest allows the read in this file alone. What it returns goes to a dialog that shows the text
 * before anything is sent (TerminalScreen), and [PasteText] decides what may be sent.
 */
internal object TerminalClipboard {
    /** The clipboard's text, or null when it holds none. Plain text only: no address in it is opened or resolved. */
    fun read(context: Context): String? {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        return item.text?.toString()
    }
}
