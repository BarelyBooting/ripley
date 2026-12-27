package com.barelybooting.rip.ui

import com.barelybooting.rip.data.RipFileOutcome
import com.barelybooting.rip.data.RipFiles
import com.barelybooting.rip.transport.sanitizeStatus

/** Words of the "Your RIP fonts and icons" screen (#6), for the tests and the user guide. */
object RipFilesText {
    const val TITLE = "Your RIP fonts and icons"
    const val EXPLAIN =
        "RIPley draws RIP screens with its own fonts and has no built-in icons. If you have the original files from a " +
            "RIP terminal, you can add copies here. RIPley then uses them in place of its own. The files stay on this phone."
    const val KINDS =
        "Fonts are .CHR files with their original names, such as TRIP.CHR. Icons are .ICN, .MSK and .HIC files. " +
            "You can pick many at once."
    const val LOADING = "Reading your files..."
    const val EMPTY = "You have not added any files."
    const val ADD = "Add files"
    const val FONTS = "Fonts"
    const val ICONS = "Icons"
    const val REMOVE = "Remove"
    const val REMOVE_ALL = "Remove all"
    const val REMOVE_ALL_TITLE = "Remove all your fonts and icons?"
    const val REMOVE_ALL_BODY = "RIPley goes back to its own fonts. The files you copied them from are not touched."
    const val CANCEL = "Cancel"
    const val REMOVED = "Removed."
    const val STORE_FAILED = "The files could not be saved. Nothing was changed."
    const val BACK = "Back"

    private const val SHOWN = 5

    private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

    /** The About line, or null when RIPley uses only its own fonts. */
    fun inUse(fonts: Int, icons: Int): String? = listOfNotNull(
        if (fonts > 0) count(fonts, "font") else null,
        if (icons > 0) count(icons, "icon") else null,
    ).takeIf { it.isNotEmpty() }?.joinToString(" and ", prefix = "RIP screens are drawn with files you added: ", postfix = ".")

    fun reason(result: RipFiles.Result): String = when (result) {
        RipFiles.Result.ADDED -> "added"
        RipFiles.Result.BAD_NAME -> "not a .CHR, .ICN, .MSK or .HIC file with a name of 1 to 8 letters or digits"
        RipFiles.Result.UNKNOWN_FONT -> "not one of the ten RIP fonts (${RipFiles.FONTS.joinToString(", ")})"
        RipFiles.Result.BAD_SIZE -> "empty, or larger than ${RipFiles.MAX_FILE / 1024} KB"
        RipFiles.Result.DAMAGED -> "damaged, or not the kind of file its name says"
        RipFiles.Result.FULL -> "no room (at most ${RipFiles.MAX_ICONS} icons and ${RipFiles.MAX_TOTAL / (1024 * 1024)} MB in all)"
        RipFiles.Result.UNREADABLE -> "could not be read"
    }

    /** How many were added, then the first few that were not, each with its reason. The names are another app's text. */
    fun outcome(outcomes: List<RipFileOutcome>): String {
        val (added, refused) = outcomes.partition { it.result == RipFiles.Result.ADDED }
        val lines = ArrayList<String>()
        lines += if (added.isEmpty()) "No files were added." else "Added ${count(added.size, "file")}."
        refused.take(SHOWN).forEach { lines += "${it.name?.let { n -> sanitizeStatus(n, 40) } ?: "A file"}: ${reason(it.result)}." }
        if (refused.size > SHOWN) lines += "${count(refused.size - SHOWN, "more file")} not added."
        return lines.joinToString("\n")
    }
}
