package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.barelybooting.rip.session.GraphicsMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.Normalizer

/** One board of a list file. Plain text throughout, already cleaned by [BbsListFile]. There is no password field. */
data class ListedBbs(
    val name: String,
    /** The Telnet host, or the SSH host when there is no Telnet. */
    val host: String,
    /** The Telnet port, or 0 for a board with SSH only. */
    val port: Int,
    val sshHost: String = "",
    /** 0 without SSH. */
    val sshPort: Int = 0,
    val sshUser: String = "",
    val location: String = "",
    val software: String = "",
    val nodes: String = "",
    /** As the list writes the date. */
    val updated: String = "",
    val description: String = "",
) {
    /** The entry for the saved boards. */
    fun toSaved(ssh: Boolean, id: String): SavedBbs = SavedBbs(
        id = id, name = QuickTexts.clean(name, BoardBackup.MAX_NAME), host = if (ssh) sshHost else host, port = if (ssh) sshPort else port,
        ssh = ssh, graphics = GraphicsMode.RIP_154, sshUser = if (ssh) sshUser else "",
    )

    companion object {
        const val MAX_FIELD = 120
        const val MAX_DESCRIPTION = 8000
    }
}

/** The list that is open: what the file was called and when it was opened (epoch milliseconds). */
class BbsList(val file: String, val openedMs: Long, val skipped: Int, val boards: List<ListedBbs>)

/** What an entry can be found by besides its fields: plain words in its text, and nothing cleverer. */
enum class BbsTopic(val label: String, words: String, /** As written, and not in the name: LORD and RIP are words too. */ exact: String? = null) {
    GAMES("Games", "games?|gaming|doors?"),
    TRADEWARS("TradeWars", "trade ?wars|tw ?2002|twgs"),
    LORD("LORD", "legend of the red dragon", "LORD"),
    FILES("Files", "files?|downloads?"),
    NETWORKS("Message networks", "fido ?net|fsx ?net|dove-?net|wwiv ?net|usenet|echomail|ftn|qwk|mess?age net(work)?s?|networked messages?"),
    AMIGA("Amiga", "amiga|amiexpress"),
    COMMODORE("Commodore", "commodore|c-?64|c-?128|petscii"),
    ATARI("Atari", "atari|atascii"),
    RIP("RIP", "ripscrip|ripterm", "RIP"),
    ;

    private val any = Regex("\\b($words)\\b", RegexOption.IGNORE_CASE)
    private val exactly = exact?.let { Regex("\\b$it\\b") }

    fun matches(b: ListedBbs): Boolean =
        any.containsMatchIn(b.description) || any.containsMatchIn(b.name) || any.containsMatchIn(b.software) || exactly?.containsMatchIn(b.description) == true
}

data class BbsListFilter(
    val query: String = "",
    /** A [BbsListIndex.Choice.key], or null for all. */
    val software: String? = null,
    val country: String? = null,
    /** Within [country]. */
    val region: String? = null,
    val ssh: Boolean = false,
    val topics: Set<BbsTopic> = emptySet(),
)

/** A list made ready for searching once, so each key typed only compares text. */
class BbsListIndex(val list: BbsList) {
    data class Choice(val key: String, val label: String, val count: Int)

    private class Row(val board: ListedBbs) {
        val text = fold(listOf(board.name, board.location, board.software, board.description).joinToString("\n"))
        val software = board.software.lowercase()
        private val place = board.location.split(',').map { it.trim() }.dropLastWhile { it.isEmpty() }
        // "City, Region, Country". With one part alone, nothing says which of the three it is.
        val countryLabel = if (place.size < 2) "" else COUNTRIES[place.last().lowercase()] ?: place.last()
        val country = countryLabel.lowercase()
        val regionLabel = if (place.size < 3) "" else place[place.size - 2]
        val region = regionLabel.lowercase()
        val topics = BbsTopic.entries.filterTo(HashSet()) { it.matches(board) }
    }

    private val rows = list.boards.map(::Row).sortedBy { fold(it.board.name) }

    val software: List<Choice> = choices(rows, { it.software }, { it.board.software })
    val countries: List<Choice> = choices(rows, { it.country }, { it.countryLabel })
    private val regions = rows.groupBy { it.country }.mapValues { (_, r) -> choices(r, { it.region }, { it.regionLabel }) }

    fun regions(country: String?): List<Choice> = country?.let { regions[it] }.orEmpty()

    /** Every word of the query has to be in the entry, and every filter has to hold. By name. */
    fun find(f: BbsListFilter): List<ListedBbs> {
        val words = fold(f.query).split(' ').filter { it.isNotEmpty() }
        return rows.filter { r ->
            (!f.ssh || r.board.sshPort > 0) && (f.software == null || r.software == f.software) && (f.country == null || r.country == f.country) &&
                (f.region == null || r.region == f.region) && r.topics.containsAll(f.topics) && words.all { it in r.text }
        }.map { it.board }
    }

    private companion object {
        val MARKS = Regex("\\p{Mn}+")

        /** Small letters without accents, so "malmo" finds "Malmö". */
        fun fold(s: String) = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

        /** One country under several names, as lists write them. */
        val COUNTRIES = listOf(
            "USA" to "usa|us|u.s.|u.s.a.|united states|united states of america", "UK" to "uk|u.k.|united kingdom|great britain",
            "Netherlands" to "netherlands|the netherlands|holland", "Russia" to "russia|russian federation",
        ).flatMap { (label, names) -> names.split('|').map { it to label } }.toMap()

        /** The values that occur, most used first, under the spelling used most. */
        fun choices(rows: List<Row>, key: (Row) -> String, label: (Row) -> String): List<Choice> =
            rows.filter { key(it).isNotEmpty() }.groupBy(key)
                .map { (k, r) -> Choice(k, r.groupingBy(label).eachCount().maxBy { it.value }.key, r.size) }
                .sortedWith(compareByDescending<Choice> { it.count }.thenBy { it.key })
    }
}

/** Text form of the list, one line each, like [SavedBbsCodec]. */
object BbsListCodec {
    private const val HEADER = "ripley-bbs-list 1"

    fun encode(l: BbsList): String = buildString {
        append(HEADER).append('\n')
        line(listOf(l.file, l.openedMs.toString(), l.skipped.toString()))
        for (b in l.boards) line(
            listOf(b.name, b.host, b.port.toString(), b.sshHost, b.sshPort.toString(), b.sshUser, b.location, b.software, b.nodes, b.updated, b.description),
        )
    }

    private fun StringBuilder.line(f: List<String>) = append(f.joinToString("\t", transform = SavedBbsCodec::esc)).append('\n')

    fun decode(text: String?): BbsList? {
        val lines = text.orEmpty().split('\n').map { it.split('\t').map(SavedBbsCodec::unesc) }
        val head = lines.getOrNull(1)
        if (lines[0] != listOf(HEADER) || head?.size != 3) return null
        val boards = lines.drop(2).mapNotNull { f ->
            if (f.size != 11) return@mapNotNull null
            val port = f[2].toIntOrNull() ?: return@mapNotNull null
            val ssh = f[4].toIntOrNull() ?: return@mapNotNull null
            ListedBbs(f[0], f[1], port, f[3], ssh, f[5], f[6], f[7], f[8], f[9], f[10])
        }
        return BbsList(head[0], head[1].toLongOrNull() ?: 0L, head[2].toIntOrNull() ?: 0, boards)
    }
}

/** Under files/datastore/ like the saved boards, so it is excluded from cloud backup and device transfer. */
private val Context.bbsListDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bbs_list",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Holds one list: the next one takes its place. */
class BbsListStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.bbsListDataStore)

    val list: Flow<BbsList?> = store.data.map { BbsListCodec.decode(it[LIST]) }

    suspend fun replace(list: BbsList) { store.edit { it[LIST] = BbsListCodec.encode(list) } }

    suspend fun remove() { store.edit { it.clear() } }

    private companion object {
        val LIST = stringPreferencesKey("list_v1")
    }
}
