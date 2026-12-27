package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A short text the user sends with a tap during a session, for one board or, with [boardId] null, for all of them.
 * RIPley never sends one by itself. It is stored as plain text, so the editor says not to keep a password here.
 */
data class QuickText(val id: String, val label: String, val text: String, val enter: Boolean, val boardId: String?) {
    /** What the list shows: the name the user gave it, or the text itself. */
    val title: String get() = label.ifBlank { text }
}

/** Pure rules for quick texts (QuickTextsTest). */
object QuickTexts {
    const val MAX_TEXT = 200
    const val MAX_LABEL = 30

    /** For each board, and once more for the texts of all boards. */
    const val MAX_PER_SCOPE = 20

    /** One line without control or direction-changing characters, at most [max] long. */
    fun clean(s: String, max: Int): String {
        val out = StringBuilder()
        for (c in s) if (!SafeText.isUnsafe(c)) out.append(c)
        return SafeText.cut(out.toString(), max)
    }

    /** A new or edited entry, or null when there is nothing to send. Blanks inside the text are kept as typed. */
    fun make(id: String, label: String, text: String, enter: Boolean, boardId: String?): QuickText? {
        val t = clean(text, MAX_TEXT)
        return if (t.isBlank()) null else QuickText(id, clean(label.trim(), MAX_LABEL), t, enter, boardId)
    }

    fun room(list: List<QuickText>, boardId: String?): Boolean = list.count { it.boardId == boardId } < MAX_PER_SCOPE

    /** Adds [q] or replaces the entry with its id. A full board, or a full global list, stays as it is. */
    fun upsert(list: List<QuickText>, q: QuickText): List<QuickText> {
        val old = list.firstOrNull { it.id == q.id }
        if (old?.boardId != q.boardId || old == null) if (!room(list, q.boardId)) return list
        return if (old == null) list + q else list.map { if (it.id == q.id) q else it }
    }

    fun delete(list: List<QuickText>, id: String): List<QuickText> = list.filterNot { it.id == id }

    fun boardDeleted(list: List<QuickText>, boardId: String): List<QuickText> = list.filterNot { it.boardId == boardId }

    /** What a session with [boardId] offers: its own first, then those for every board. */
    fun forBoard(list: List<QuickText>, boardId: String?): List<QuickText> =
        list.filter { boardId != null && it.boardId == boardId } + list.filter { it.boardId == null }

    /** Never into a password question, where a tap would send, and maybe show, the wrong thing; nor into a transfer. */
    fun maySend(maskedOpen: Boolean, atPasswordPrompt: Boolean, transferBusy: Boolean): Boolean =
        !maskedOpen && !atPasswordPrompt && !transferBusy
}

/** Characters that have no place in a stored one-line text, whether typed, pasted or read from a backup file. */
object SafeText {
    /** Controls, line breaks and characters that reorder or hide text. Joiners stay: names may hold an emoji. */
    fun isUnsafe(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        Character.FORMAT -> c != '\u200D' && c != '\u200C'
        else -> false
    }

    /** True when [s] is at most [max] long and has no unsafe character and no half of a surrogate pair. */
    fun isSafe(s: String, max: Int): Boolean {
        if (s.length > max) return false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (isUnsafe(c) || c.isLowSurrogate()) return false
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i++
            }
            i++
        }
        return true
    }

    /** [s] cut to [max], never in the middle of a surrogate pair. */
    fun cut(s: String, max: Int): String = when {
        s.length <= max -> s
        max > 0 && s[max - 1].isHighSurrogate() -> s.substring(0, max - 1)
        else -> s.substring(0, max)
    }
}

/** Text form of the list, one line each, like [SavedBbsCodec]. A damaged line is skipped, never the whole list. */
object QuickTextCodec {
    const val HEADER = "ripley-quick-texts 1"

    fun encode(list: List<QuickText>): String = buildString {
        append(HEADER).append('\n')
        for (q in list) {
            append(listOf(q.id, q.label, q.text, if (q.enter) "1" else "0", q.boardId.orEmpty()).joinToString("\t", transform = SavedBbsCodec::esc))
            append('\n')
        }
    }

    fun decode(text: String?): List<QuickText> {
        val lines = text.orEmpty().split('\n')
        if (lines.first() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val f = line.split('\t').map(SavedBbsCodec::unesc)
            if (f.size != 5 || f[0].isEmpty()) null else QuickTexts.make(f[0], f[1], f[2], f[3] == "1", f[4].ifEmpty { null })
        }
    }
}

/** Under files/datastore/ like the board list, so it is excluded from cloud backup and device transfer. */
private val Context.quickTextsDataStore: DataStore<Preferences> by preferencesDataStore(name = "quick_texts")

class QuickTextStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.quickTextsDataStore)

    val texts: Flow<List<QuickText>> = store.data.map { QuickTextCodec.decode(it[LIST]) }

    suspend fun update(change: (List<QuickText>) -> List<QuickText>) {
        store.edit { p -> p[LIST] = QuickTextCodec.encode(change(QuickTextCodec.decode(p[LIST]))) }
    }

    private companion object {
        val LIST = stringPreferencesKey("quick_texts_v1")
    }
}
