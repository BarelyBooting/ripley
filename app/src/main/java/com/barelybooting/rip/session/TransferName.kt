package com.barelybooting.rip.session

/**
 * A file name from the board, reduced to a harmless suggestion for the system picker, where the person sees it and
 * can change it (#9). Only the last path part is used, only plain ASCII is kept (so no hidden direction marks or
 * look-alikes), and it can be neither hidden nor empty. The app never builds a path from it.
 */
object TransferName {
    const val MAX = 64
    const val FALLBACK = "download.bin"
    private const val MAX_EXTENSION = 12

    fun clean(raw: ByteArray): String = clean(String(raw, Charsets.ISO_8859_1))

    fun clean(raw: String): String {
        val last = raw.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(':')
        val safe = last.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in KEEP) it else '_' }
            .joinToString("").trimStart('.', ' ', '-').trimEnd('.', ' ')
        if (safe.none { it.isLetterOrDigit() }) return FALLBACK
        if (safe.length <= MAX) return safe
        val ext = safe.substringAfterLast('.', "").take(MAX_EXTENSION)
        return if (ext.isEmpty()) safe.take(MAX).trimEnd('.', ' ') else safe.take(MAX - ext.length - 1).trimEnd('.', ' ') + "." + ext
    }

    /** Two picked files can end up with one clean name, and the board would replace the first with the second. */
    fun distinct(names: List<String>): List<String> {
        val taken = HashSet<String>()
        return names.map { n ->
            val dot = n.lastIndexOf('.').takeIf { it > 0 } ?: n.length
            // Boards on DOS and Windows see no difference in case.
            generateSequence(1) { it + 1 }
                .map { if (it == 1) n else n.take(minOf(dot, MAX - 5 - (n.length - dot)).coerceAtLeast(1)) + "-$it" + n.drop(dot) }
                .first { taken.add(it.lowercase()) }
        }
    }

    private const val KEEP = "._-+()[]!#$%&@~=, "
}
