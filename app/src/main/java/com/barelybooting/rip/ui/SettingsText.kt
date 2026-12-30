package com.barelybooting.rip.ui

import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.BoardBackup
import com.barelybooting.rip.data.QuickTexts
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.BackupState
import com.barelybooting.rip.session.LogFault
import com.barelybooting.rip.session.LogState
import java.util.Locale

/** Words of the settings screen. */
object SettingsText {
    const val TITLE = "Settings"
    const val SOUND = "Sound"
    const val SOUND_NOTE = "Sound and music that a board sends."
    const val DIAL = "Dialing sound"
    const val DIAL_NOTE = "Plays a real modem call before you connect, 10 to 15 seconds. It matches the modem speed. Enter skips it. Needs Sound on."
    const val SPEED = "Modem speed"
    const val SPEED_NOTE = "Draws screens as slowly as a modem did. File transfers stay at full speed."
    const val THEME = "App theme"
    const val THEME_NOTE = "Colors the app's own screens. What a board draws is never recolored."
    const val FONT = "Terminal font"
    const val FONT_NOTE = "The classic font has the characters boards were drawn with. Any other character uses the phone's font."
}

/** Words of the quick texts. */
object QuickTextWords {
    const val BUTTON = "Quick texts"
    const val EXPLAIN = "Short texts you send with a tap during a session, such as your handle. RIPley never sends one by itself."
    const val WARNING = "Do not store passwords here. Quick texts are saved unprotected and are included in backups."
    const val NONE = "No quick texts yet. Your thumbs are doing all the work."
    const val EVERY_BOARD = "Every board"
    const val THIS_BOARD = "This board only"
    const val ADD = "Add quick text"
    const val EDIT = "Edit quick texts"
    const val EDIT_TITLE = "Quick text"
    const val LABEL = "Name (optional)"
    const val TEXT = "Text to send"
    const val ENTER = "Press Enter after it"
    const val SAVE = "Save"
    const val CANCEL = "Cancel"
    const val DELETE = "Delete"
    const val CLOSE = "Close"
    const val REFUSED = "The board is asking for a password, so quick texts are off. Use the Password button."
    const val NOT_SENT = "Not sent. The session is not ready for typing right now."
    const val FULL = "That is the limit: ${QuickTexts.MAX_PER_SCOPE} quick texts. Delete one first."
}

/** Words of saving a session to a file. */
object SessionLogText {
    const val BUTTON = "Save session"
    const val TITLE = "Save this session to a file"
    const val BODY =
        "Writes what the board sends from now on to a file you choose. What you type is not written, though most boards " +
            "send it back to the screen. File transfers are left out."

    /** The rule of SecretGate in the user's words. */
    const val NOTE =
        "While the board asks for a password or the Password button is in use, nothing is written, and it stays that " +
            "way until you carry on after logging in. RIPley cannot recognize every password question. If it shows no " +
            "hint, use the Password button. The file is not encrypted."
    const val PLAIN = "Plain text"
    const val PLAIN_NOTE = "Easy to read. No colors or RIP pictures."
    const val ANSI = "Raw ANSI"
    const val ANSI_NOTE = "The board's own bytes, for an ANSI viewer."
    const val STOP = "Stop saving"
    const val CANCEL = "Cancel"
    const val OK = "OK"
    const val NO_PICKER = "This device has no file picker, so RIPley cannot save a file."
    const val HIDDEN_MARK = "Show controls. This session is being saved to a file"

    fun button(s: LogState?): String = when {
        s !is LogState.Saving -> BUTTON
        s.finishing -> "Finishing file"
        s.paused -> "\u25CF Saving paused"
        else -> "\u25CF Saving ${size(s.bytes)}"
    }

    fun saving(s: LogState.Saving): String =
        "Written so far: ${size(s.bytes)}." + if (s.paused) " Paused, so that a password cannot get into the file." else ""

    fun endedTitle(s: LogState.Ended): String = if (s.fault == null) "Session saved" else "Saving stopped"

    fun endedBody(s: LogState.Ended): String = when (s.fault) {
        null -> "The file has ${size(s.bytes)}."
        LogFault.LIMIT -> "The file reached its limit of ${size(com.barelybooting.rip.session.SessionLog.MAX_BYTES)}. Everything up to there is saved. The session is not affected."
        LogFault.STORAGE ->
            "The file could not be written. The storage may be full, or the file may have been moved or deleted. " +
                (if (s.bytes > 0) "It may hold the first ${size(s.bytes)}. " else "") + "The session is not affected."
        LogFault.TOO_SLOW -> "The storage could not keep up with the board. The file ends early. The session is not affected."
        LogFault.NO_SESSION -> "The session had already ended, so there was nothing to save."
    }

    fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes bytes"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

/** Words of board-list backup and restore. */
object BackupText {
    const val TITLE = "Back up and restore"
    const val EXPLAIN = "Saves your boards, favorites, quick texts and these settings to a file you keep, for a new phone for example."
    const val NOT_INCLUDED =
        "Not in the file: passwords (RIPley never stores them), your SSH private key and the SSH host keys you trust. " +
            "The file is not encrypted. It shows which boards you use and your user names there."
    const val EXPORT = "Back up to a file"
    const val IMPORT = "Restore from a file"
    const val WORKING = "Working\u2026"
    const val PREVIEW_TITLE = "Restore from this file?"
    const val KEEPS = "Nothing is deleted. Boards added from a file do not use your SSH key until you turn that on, and each SSH server's key is checked as usual."
    const val APPLY = "Restore"
    const val CANCEL = "Cancel"
    const val OK = "OK"
    const val NO_PICKER = "This device has no file picker, so RIPley cannot choose a file."

    fun count(n: Int, one: String, many: String = one + "s"): String = if (n == 1) "1 $one" else "$n $many"

    fun summary(p: BackupState.Preview): String =
        "Adds ${count(p.plan.added.size, "board")}, updates ${count(p.plan.updated.size, "board")}, adds ${count(p.quick.added.size, "quick text")}." +
            (if (p.plan.unchanged > 0) " ${count(p.plan.unchanged, "board")} already up to date." else "") +
            (if (p.quick.noRoom > 0) " No room for ${count(p.quick.noRoom, "quick text")}." else "")

    fun board(b: SavedBbs): String =
        "${b.displayName}: ${b.host}:${b.port}, ${if (b.ssh) "SSH, user ${b.sshUser}" else "Telnet (unencrypted)"}"

    fun update(old: SavedBbs, new: SavedBbs): String =
        if (old.displayName == new.displayName) board(new) else "${board(old)}, renamed to ${new.displayName}"

    /** A Telnet copy of an SSH board: allowed, as its own entry, and never without saying so. */
    fun telnet(b: SavedBbs): String =
        "${b.host} is already saved with SSH. The file adds a separate Telnet entry for it, which is not encrypted. Your SSH entry stays as it is."

    fun settings(now: AppSettings, new: AppSettings): String? {
        val changes = listOfNotNull(
            if (now.sound != new.sound) "sound ${if (new.sound) "on" else "off"}" else null,
            if (now.theme != new.theme) "theme ${new.theme.label}" else null,
            if (now.font != new.font) "font ${new.font.label}" else null,
            if (now.speed != new.speed) "modem speed ${new.speed.label}" else null,
            if (now.dialSound != new.dialSound) "dialing sound ${if (new.dialSound) "on" else "off"}" else null,
        )
        return if (changes.isEmpty()) null else "Settings: ${changes.joinToString(", ")}."
    }

    fun exported(s: BackupState.Exported): String =
        "Saved ${count(s.boards, "board")} and ${count(s.quickTexts, "quick text")}." +
            if (s.leftOut > 0) " ${count(s.leftOut, "entry", "entries")} could not be included." else ""

    fun imported(s: BackupState.Imported): String =
        "Added ${count(s.added, "board")} and ${count(s.quickTexts, "quick text")}, updated ${count(s.updated, "board")}."

    fun failed(why: BackupState.Why): String = when (why) {
        BackupState.Why.CANNOT_WRITE -> "The file could not be written. No backup was made."
        BackupState.Why.CANNOT_READ -> "The file could not be read. Nothing was changed."
        BackupState.Why.TOO_LARGE -> "The file is too large for a RIPley backup. Nothing was changed."
        BackupState.Why.NOT_A_BACKUP -> "This is not a RIPley backup, or it is damaged or was edited. Nothing was changed."
        BackupState.Why.TOO_MANY_BOARDS -> "The list would have more than ${BoardBackup.MAX_BOARDS} boards. Nothing was changed."
        BackupState.Why.NOT_STORED -> "The restore could not be completed. Check your list and try again."
    }
}
