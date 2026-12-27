package com.barelybooting.rip.data

/**
 * #6: the rules for fonts and icons the user imports, without Android. RIPley ships no historical font or icon file;
 * a user who has them can add copies. File names and contents come from outside and are not trusted.
 */
object RipFiles {
    /** The same limits as app/src/main/cpp/standin/ripley_user_files.h; RipFilesTest compares them. */
    const val MAX_FILE = 131072
    const val MAX_TOTAL = 3 * 1024 * 1024
    const val MAX_ICONS = 512

    /** What became of one picked file. [code] is the native parser's answer; the others are decided here. */
    enum class Result(val code: Int?) {
        ADDED(0), BAD_NAME(1), UNKNOWN_FONT(2), BAD_SIZE(3), DAMAGED(4), FULL(5), UNREADABLE(null);

        companion object {
            /** An answer nobody defined is treated as damage, never as success. */
            fun of(code: Int): Result = entries.firstOrNull { it.code == code } ?: DAMAGED
        }
    }

    /** The ten names RIPscrip has a font number for. */
    val FONTS = listOf("TRIP", "LITT", "SANS", "GOTH", "SCRI", "SIMP", "TSCR", "LCOM", "EURO", "BOLD").map { "$it.CHR" }

    private val NAME = Regex("""[A-Za-z0-9!#$%&'()@^_`{}~-]{1,8}\.(?:CHR|ICN|MSK|HIC|chr|icn|msk|hic|Chr|Icn|Msk|Hic)""")

    /**
     * The DOS file name in capitals, or null when it is not one. It is matched before the case changes, so a letter
     * whose capital happens to be ASCII cannot slip in. The name is a key in the store and never becomes a path.
     */
    fun cleanName(shown: String?): String? = shown?.takeIf(NAME::matches)?.uppercase(java.util.Locale.ROOT)

    fun isFont(name: String): Boolean = name.endsWith(".CHR")

    /** Whether [files] with [name] added or replaced stays inside the limits. */
    fun fits(files: Map<String, ByteArray>, name: String, size: Int): Boolean {
        val others = files.filterKeys { it != name }
        val icons = others.keys.count { !isFont(it) } + if (isFont(name)) 0 else 1
        return icons <= MAX_ICONS && others.values.sumOf { it.size.toLong() } + size <= MAX_TOTAL
    }
}

/** One file from the picker: the name its app gave, and at most one byte more than [RipFiles.MAX_FILE]; null = could not be read. */
class PickedRipFile(val name: String?, val bytes: ByteArray?)

/** [name] is what the picker showed, so a screen has to clean it before it shows it. */
data class RipFileOutcome(val name: String?, val result: RipFiles.Result)
