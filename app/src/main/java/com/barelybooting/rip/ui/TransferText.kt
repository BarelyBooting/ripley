package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.session.FileTransfer
import com.barelybooting.rip.session.TransferNotice
import com.barelybooting.rip.session.TransferState
import java.util.Locale

/** Words of the file transfer dialogs (#9), pure so the JVM tests can read them. */
object TransferText {
    const val DOWNLOAD_TITLE = "The board wants to send a file"
    const val DOWNLOAD_BODY =
        "It started a ZMODEM download. If you agree, RIPley asks for the file's name and size, and then you choose where to save it."
    const val UPLOAD_TITLE = "The board is ready for a file"
    const val UPLOAD_BODY = "It started a ZMODEM upload. Choose one file to send. The board gets the file and its name."
    const val RECEIVE = "Receive"
    const val REFUSE = "Refuse"
    const val CHOOSE_UPLOAD = "Choose a file"

    const val WAITING_TITLE = "Waiting for the board"
    const val WAITING_BODY = "No file is being received right now."

    const val FILE_TITLE = "Save this file?"
    const val SAVE = "Choose where to save"
    const val SKIP = "Skip this file"
    const val CANCEL = "Cancel transfer"
    const val CAUTION = "The name and size come from the board. RIPley saves the file and does not open it. Only open files you trust."

    const val STOPPING_TITLE = "Stopping the transfer"
    const val STOPPING_BODY = "Waiting for the board to stop sending."
    const val OK = "OK"

    fun name(f: TransferState.File): String = "Suggested name: ${f.name}"

    fun size(size: Long?): String = if (size == null) "Size: not given" else "Size: ${bytes(size)}"

    /** Null when this is the last file, as far as the board says. */
    fun more(after: Int): String? = when {
        after <= 0 -> null
        after == 1 -> "1 more file after this one. RIPley asks about each."
        else -> "$after more files after this one. RIPley asks about each."
    }

    val tooLarge: String get() = "This file is larger than RIPley's limit of ${bytes(FileTransfer.MAX_FILE)}. Skip it or cancel."

    fun notice(n: TransferNotice): String = when (n) {
        TransferNotice.NO_SPACE -> "There is not enough free space there for this file. Choose another place."
        TransferNotice.CANNOT_OPEN -> "RIPley could not write there. Choose another place."
    }

    fun runningTitle(upload: Boolean): String = if (upload) "Sending" else "Receiving"

    /** "1.5 MB of 3.0 MB (50%)", or only the amount when the size is unknown. */
    fun progress(r: TransferState.Running): String {
        val total = r.total
        return if (total == null || total <= 0) bytes(r.done) else "${bytes(r.done)} of ${bytes(total)} (${percent(r)}%)"
    }

    fun percent(r: TransferState.Running): Int = ((fraction(r) ?: 0f) * 100).toInt()

    fun fraction(r: TransferState.Running): Float? =
        r.total?.takeIf { it > 0 }?.let { (r.done.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }

    /** Rate and time left; empty until there is something to measure. */
    fun rate(r: TransferState.Running): String {
        if (r.bytesPerSecond <= 0) return ""
        val left = r.total?.let { (it - r.done).coerceAtLeast(0) / r.bytesPerSecond }
        return "${bytes(r.bytesPerSecond)} per second" + (left?.let { ", about ${duration(it)} left" } ?: "")
    }

    fun duration(seconds: Long): String = when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    }

    fun bytes(n: Long): String = when {
        n < 1024 -> if (n == 1L) "1 byte" else "$n bytes"
        n < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", n / 1024.0)
        n < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", n / (1024.0 * 1024))
        else -> String.format(Locale.ROOT, "%.1f GB", n / (1024.0 * 1024 * 1024))
    }

    fun endedTitle(e: TransferState.Ended): String = when {
        e.fault == null && e.files == 0 -> "No file transferred"
        e.fault == null -> if (e.upload) "File sent" else "File saved"
        else -> "Transfer not finished"
    }

    fun endedBody(e: TransferState.Ended): String {
        val lines = ArrayList<String>()
        if (e.fault == null) {
            lines += when {
                e.files == 0 -> "The board ended the transfer and no file was saved."
                e.upload -> "The board has all of ${e.name}."
                e.files == 1 -> "${e.name} is complete."
                else -> "${e.files} files are complete."
            }
        } else {
            lines += reason(e.fault)
            when (e.partial) {
                TransferState.Partial.NONE -> {}
                TransferState.Partial.REMOVED -> lines += "The incomplete file was removed."
                TransferState.Partial.LEFT_BEHIND ->
                    lines += "An incomplete file is still where you chose to save ${e.name ?: "it"}. Delete it; it is not usable."
            }
            if (e.upload && e.files > 0) lines += "The board has the whole file."
            if (!e.upload && e.files > 0) lines += if (e.files == 1) "1 earlier file is complete." else "${e.files} earlier files are complete."
        }
        return lines.joinToString(" ")
    }

    fun reason(f: TransferFault): String = when (f) {
        TransferFault.CANCELLED_HERE -> "You cancelled the transfer."
        TransferFault.CANCELLED_BY_BOARD -> "The board cancelled the transfer."
        TransferFault.CONNECTION_LOST -> "The connection ended during the transfer."
        TransferFault.NO_ANSWER -> "The board stopped answering."
        TransferFault.TOO_MANY_ERRORS ->
            "Too much of the data arrived damaged. The board's connection may not carry files correctly; try SSH if it offers it."
        TransferFault.TOO_LARGE -> "The file is larger than RIPley's limit of ${bytes(FileTransfer.MAX_FILE)}."
        TransferFault.SIZE_MISMATCH -> "The file was not the size the board said it would be."
        TransferFault.ENDED_EARLY -> "The board ended the transfer before the file was complete."
        TransferFault.STORAGE -> "The file could not be saved. The storage may be full or no longer available."
        TransferFault.UNREADABLE -> "The file you chose could not be read."
        TransferFault.REFUSED_BY_BOARD -> "The board did not take the file. It may already have one with that name."
        TransferFault.COMMAND_REFUSED -> "The board asked RIPley to run a command. RIPley never does that."
        TransferFault.WRONG_PROTOCOL -> "The board is using another protocol than the one you chose (XMODEM or YMODEM)."
        TransferFault.PROTOCOL -> "The board broke the rules of the transfer."
    }
}
