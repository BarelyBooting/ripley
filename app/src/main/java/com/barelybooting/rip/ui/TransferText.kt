package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.session.FileTransfer
import com.barelybooting.rip.session.PartialFiles
import com.barelybooting.rip.session.TransferNote
import com.barelybooting.rip.session.TransferNotice
import com.barelybooting.rip.session.TransferState
import java.util.Locale

/** Words of the file transfer dialogs (#9), pure so the JVM tests can read them. */
object TransferText {
    const val DOWNLOAD_TITLE = "The board wants to send a file"
    const val DOWNLOAD_BODY =
        "It started a ZMODEM download. If you agree, RIPley asks for the file's name and size, and then you choose where to save it."
    const val UPLOAD_TITLE = "The board is ready for a file"
    const val UPLOAD_BODY = "It started a ZMODEM upload. Choose one or more files to send. The board gets the files and their names."
    const val RECEIVE = "Receive"
    const val REFUSE = "Refuse"
    const val CHOOSE_UPLOAD = "Choose files"

    const val BUTTON = "Transfer"
    const val MENU_TITLE = "Transfer a file"
    const val MENU_BODY =
        "Start the transfer on the board first, then choose the same protocol and direction here. " +
            "ZMODEM needs none of this: RIPley sees it start and asks you. Use it when the board offers it."
    const val MENU_PROTOCOL = "Protocol"
    const val MENU_RECEIVE = "Receive from the board"
    const val MENU_SEND = "Send to the board"
    const val CLOSE = "Close"

    fun protocol(p: ManualProtocol): String = when (p) {
        ManualProtocol.YMODEM -> "YMODEM"
        ManualProtocol.XMODEM_1K -> "XMODEM-1K"
        ManualProtocol.XMODEM -> "XMODEM"
    }

    fun aboutProtocol(p: ManualProtocol): String = when (p) {
        ManualProtocol.YMODEM -> "One or more files. The board gets or gives their names and sizes."
        ManualProtocol.XMODEM_1K, ManualProtocol.XMODEM ->
            "One file without a name or size. Up to 1,023 filler bytes can be added at its end."
    }

    const val WAITING_TITLE = "Waiting for the board"
    const val WAITING_BODY = "No file is being received right now."

    const val FILE_TITLE = "Save this file?"
    const val SAVE = "Choose where to save"
    const val SAVE_CONTINUED = "Continue: choose where to save"
    const val SAVE_FRESH = "Start again: choose where to save"
    const val SAVE_ALL = "Save all in one folder"
    const val SAVE_ALL_NOTE =
        "With one folder RIPley does not ask about each file. It adds new files there and replaces none. " +
            "Some places, such as Downloads itself, need a folder of their own."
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
        after == 1 -> "1 more file after this one."
        else -> "$after more files after this one."
    }

    fun kept(f: TransferState.File): String? = f.keptBytes?.let {
        "RIPley kept ${bytes(it)} of this file from a download that broke off. " +
            "It checks that part with the board before it goes on, and starts again if the board cannot confirm it."
    }

    val tooLarge: String get() = "This file is larger than RIPley's limit of ${bytes(FileTransfer.MAX_FILE)}."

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

    /** "File 2 of 5", and how far the whole batch is when its size is known. Null for a single file. */
    fun batch(r: TransferState.Running): String? {
        val b = r.batch ?: return null
        val all = b.total?.takeIf { it > 0 }
        return "File ${b.index} of ${b.count}" + if (all == null) "" else ", ${bytes(b.done + r.done)} of ${bytes(all)} in all"
    }

    fun batchFraction(r: TransferState.Running): Float? {
        val b = r.batch ?: return null
        val all = b.total?.takeIf { it > 0 } ?: return null
        return ((b.done + r.done).toDouble() / all).coerceIn(0.0, 1.0).toFloat()
    }

    fun note(n: TransferNote): String = when (n) {
        TransferNote.CHECKING -> "Checking the part RIPley kept."
        TransferNote.CONTINUED -> "The board confirmed the part RIPley kept. The download goes on from there."
        TransferNote.RESTARTED -> "The kept part could not be used, so the download starts from the beginning."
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
        e.fault == null -> (if (e.files > 1) "Files " else "File ") + if (e.upload) "sent" else "saved"
        else -> "Transfer not finished"
    }

    fun endedBody(e: TransferState.Ended): String {
        val lines = ArrayList<String>()
        if (e.fault == null) {
            lines += when {
                e.files == 0 -> "The board ended the transfer and no file was saved."
                e.upload && e.files > 1 -> "The board has all of ${e.files} files."
                e.upload -> "The board has all of ${e.name}."
                e.files == 1 -> "${e.name} is complete."
                else -> "${e.files} files are complete."
            }
            if (e.skipped > 0) lines += notTaken(e.skipped)
            if (e.filler > 0) lines += filler(e)
        } else {
            lines += reason(e.fault)
            // Which one, when there were several.
            if (e.files + e.skipped > 0 && e.name != null) lines += "It stopped at ${e.name}."
            when (e.partial) {
                TransferState.Partial.NONE -> {}
                TransferState.Partial.REMOVED -> lines += "The incomplete file was removed."
                TransferState.Partial.LEFT_BEHIND ->
                    lines += "An incomplete file is still where you chose to save ${e.name ?: "it"}. Delete it; it is not usable."
            }
            if (e.keep != null) lines += "RIPley can keep the ${bytes(e.keep)} that arrived, for up to ${PartialFiles.MAX_AGE_DAYS} days, and go on from there the next time this board offers the same file."
            if (e.keepFailed) lines += "The part that arrived could not be kept."
            if (e.upload && e.files > 0) lines += if (e.files == 1) "The board has 1 whole file." else "The board has ${e.files} whole files."
            if (e.upload && e.skipped > 0) lines += notTaken(e.skipped)
            if (!e.upload && e.files > 0) lines += if (e.files == 1) "1 earlier file is complete." else "${e.files} earlier files are complete."
        }
        return lines.joinToString(" ")
    }

    const val KEEP = "Keep the part"
    const val DELETE = "Delete it"

    private fun notTaken(n: Int): String =
        if (n == 1) "The board did not take 1 file. It may already have one with that name."
        else "The board did not take $n files. It may already have files with those names."

    /** XMODEM fills up its last block. RIPley says so and never cuts anything off by itself. */
    private fun filler(e: TransferState.Ended): String =
        if (e.upload) {
            "This protocol sends whole blocks, so the board's copy has ${bytes(e.filler.toLong())} of filler at the end."
        } else {
            "The last ${bytes(e.filler.toLong())} may be filler that this protocol adds. RIPley cannot tell, so it left them in the file."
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
