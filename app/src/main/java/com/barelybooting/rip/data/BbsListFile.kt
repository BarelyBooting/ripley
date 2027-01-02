package com.barelybooting.rip.data

import com.barelybooting.rip.protocol.Ansi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Reads a BBS list file the user already has. Four kinds: a long text list (dashed lines between the entries), a CSV
 * table, a SyncTERM phone book, and a ZIP that holds any of them. The contents decide, not the file's name.
 *
 * The file is somebody else's. Every size has a limit, an entry that makes no sense is skipped and counted, and a
 * password in it is never read out: not the phone book's field, and not the second half of "user:password@host".
 */
object BbsListFile {
    /** The picked file. */
    const val MAX_BYTES = 4 * 1024 * 1024
    /** Everything in a ZIP together, unpacked. Files of other kinds count too, as they have to be unpacked to get past them. */
    const val MAX_UNPACKED = 8 * 1024 * 1024
    const val MAX_ZIP_FILES = 100
    const val MAX_BOARDS = 5000
    private const val MAX_LINE = 4000

    /** [skipped]: entries without a usable address, and those past [MAX_BOARDS]. */
    class Content(val boards: List<ListedBbs>, val skipped: Int)

    sealed interface Result {
        class Read(val content: Content) : Result
        data object TooLarge : Result
        /** No board in it, or a damaged ZIP. */
        data object NotAList : Result
    }

    fun read(bytes: ByteArray): Result {
        if (bytes.size > MAX_BYTES) return Result.TooLarge
        val zip = bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && bytes[2] < 8 && bytes[3] < 9
        val files = if (!zip) listOf("" to bytes) else try {
            unzip(bytes) ?: return Result.TooLarge
        } catch (e: IOException) {
            return Result.NotAList
        } catch (e: IllegalArgumentException) { // a name in the ZIP that is not text
            return Result.NotAList
        }
        // The long text comes first: it has the descriptions. The others fill its gaps.
        val lists = files.map { (kind, data) -> kind to parse(decode(data)) }
            // A phone book for another program, under another name, leaves out what kind of connection its ports are for.
            .filter { (kind, list) -> kind in setOf("", "lst") || list.first != PHONE_BOOK }.map { it.second }
            .sortedWith(compareBy({ it.first }, { -it.second.boards.size })).map { it.second }
        val all = merge(lists)
        return if (all.boards.isEmpty()) Result.NotAList else Result.Read(all)
    }

    /** The text files in [bytes] with their kind, or null when there is more in it than the limits allow. A ZIP within it is not opened, and no name becomes a path. */
    private fun unzip(bytes: ByteArray): List<Pair<String, ByteArray>>? {
        val out = ArrayList<Pair<String, ByteArray>>()
        var room = MAX_UNPACKED
        var files = 0
        ZipInputStream(ByteArrayInputStream(bytes), Charsets.ISO_8859_1).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: return out
                if (++files > MAX_ZIP_FILES) return null
                val kind = entry.name.substringAfterLast('.').lowercase()
                val keep = kind in setOf("txt", "csv", "lst")
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    room -= n
                    if (room < 0) return null
                    if (keep) data.write(buffer, 0, n)
                }
                if (keep) out += kind to data.toByteArray()
            }
        }
    }

    /**
     * UTF-8 if the bytes are, give or take a damaged character. Otherwise CP437, the encoding of DOS text files, or
     * Latin-1 when the bytes that are letters there outnumber those that are letters or line drawing in CP437.
     */
    internal fun decode(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        val bad = utf8.count { it == '\uFFFD' }
        if (bad * 10 <= utf8.count { it.code >= 0x80 && it != '\uFFFD' }) return utf8.removePrefix("\uFEFF")
        val latin = bytes.count { (it.toInt() and 0xFF) >= 0xE0 }
        val dos = bytes.count { (it.toInt() and 0xFF) in 0x80..0xDF }
        if (latin > dos) return String(bytes, Charsets.ISO_8859_1)
        return String(CharArray(bytes.size) { Ansi.CP[bytes[it].toInt() and 0xFF] })
    }

    private const val PHONE_BOOK = 2

    /** What [text] holds, with the rank of its format for [merge]. */
    private fun parse(text: String): Pair<Int, Content> {
        val lines = text.lineSequence().map { it.take(MAX_LINE) }
        val first = lines.firstOrNull { it.isNotBlank() }.orEmpty()
        return when {
            csvFields(first).orEmpty().any { it.equals("TelnetAddress", ignoreCase = true) } -> 1 to csv(text)
            first.trimStart().startsWith("[") || lines.take(200).any { it.trimStart().startsWith("[") && it.trimEnd().endsWith("]") } &&
                lines.any { it.substringBefore('=').trim().equals("Address", ignoreCase = true) && '=' in it } -> PHONE_BOOK to phoneBook(text)
            else -> 0 to longText(text)
        }
    }

    private class Collector {
        val boards = ArrayList<ListedBbs>()
        var skipped = 0
        fun add(b: ListedBbs?) { if (b == null || boards.size == MAX_BOARDS) skipped++ else boards += b }
        fun content() = Content(boards, skipped)
    }

    // ---- the long text ----

    private val LABELS = setOf("last updated", "telnet", "ssh", "web", "email", "location", "dial-up", "software")

    internal fun longText(text: String): Content {
        val out = Collector()
        var entry = ArrayList<String>()
        fun end() {
            longEntry(entry, out)
            entry = ArrayList()
        }
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.length >= 20 && t.all { it == '-' }) end() else entry += line.take(MAX_LINE)
        }
        end()
        return out.content()
    }

    private fun longEntry(lines: List<String>, out: Collector) {
        val start = lines.indexOfFirst { it.isNotBlank() }
        if (start < 0) return
        val fields = HashMap<String, String>()
        var at = start + 1
        while (at < lines.size && "software" !in fields) {
            val line = lines[at].trim()
            val label = line.substringBefore(':', "").lowercase()
            if (line.isNotEmpty() && (label !in LABELS || fields.put(label, line.substringAfter(':').trim()) != null)) break
            at++
        }
        // The file's own introduction and its last lines sit between dashed lines too, and are not entries.
        if (listOf("last updated", "location", "software").none { it in fields }) return
        val software = fields["software"].orEmpty()
        val nodes = Regex("Total Nodes:\\s*(\\d{1,5})\\b").find(software)?.groupValues?.get(1)
        out.add(
            board(
                // A star marks an entry that is new in the list.
                name = lines[start].trim().removePrefix("* "), telnet = fields["telnet"].orEmpty(), ssh = fields["ssh"].orEmpty(),
                location = fields["location"].orEmpty(), software = software.substringBefore("Total Nodes:").substringBefore("Login:"),
                nodes = nodes.orEmpty(), updated = fields["last updated"].orEmpty(), description = description(lines.drop(at)),
            ),
        )
    }

    private const val WRAP = 74

    /** The free text without HTML leftovers. Lines broken only because they were full are joined again, for a narrower screen. */
    private fun description(lines: List<String>): String {
        val out = StringBuilder()
        var previous = ""
        for (raw in lines) {
            val line = entities(raw).map { if (it == '\t' || it == '\u00A0') ' ' else it }.joinToString("").let { QuickTexts.clean(it, MAX_LINE) }.trimEnd()
            when {
                line.isEmpty() -> if (previous.isNotEmpty()) out.append('\n')
                out.isEmpty() -> out.append(line)
                previous.isNotEmpty() && line[0] != ' ' && previous.length + 1 + line.substringBefore(' ').length > WRAP -> out.append(' ').append(line)
                else -> out.append('\n').append(line)
            }
            previous = line
            if (out.length > ListedBbs.MAX_DESCRIPTION) break
        }
        return SafeText.cut(out.toString(), ListedBbs.MAX_DESCRIPTION).trim()
    }

    private val ENTITY = mapOf("&nbsp;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'")
    private val ENTITIES = Regex(ENTITY.keys.joinToString("|"))
    private fun entities(s: String) = ENTITIES.replace(s) { ENTITY.getValue(it.value) }

    // ---- the table ----

    internal fun csv(text: String): Content {
        val out = Collector()
        val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) return out.content()
        val header = csvFields(lines.next().take(MAX_LINE)).orEmpty().map { it.lowercase() }
        for (line in lines) {
            val row = if (line.length > MAX_LINE) null else csvFields(line)
            // More fields than columns: a stray comma, so nothing says which field is which.
            if (row == null || row.size > header.size) { out.add(null); continue }
            fun field(name: String) = row.getOrNull(header.indexOf(name)).orEmpty()
            val host = field("telnetaddress")
            val port = field("bbsport")
            val sshPort = field("sshport")
            out.add(
                board(
                    name = field("bbsname"), telnet = if (port.isEmpty()) host else "$host:$port",
                    ssh = if (sshPort.isEmpty()) "" else ":$sshPort", location = field("location"), software = field("software"),
                ),
            )
        }
        return out.content()
    }

    /** One line's fields, or null when a quote in it is never closed. */
    private fun csvFields(line: String): List<String>? {
        val out = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && line.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += field.toString().trim(); field.clear() }
                else -> field.append(c)
            }
            i++
        }
        out += field.toString().trim()
        return if (quoted) null else out
    }

    // ---- the phone book ----

    internal fun phoneBook(text: String): Content {
        val out = Collector()
        var name: String? = null
        val keys = HashMap<String, String>()
        fun end() {
            name?.let { out.add(phoneBookEntry(it, keys)) }
            keys.clear()
        }
        for (raw in text.lineSequence()) {
            val line = raw.take(MAX_LINE).trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                end()
                name = line.substring(1, line.length - 1)
            } else {
                val key = line.substringBefore('=', "").trim().lowercase()
                // Only these are looked at, so a password in the file goes nowhere.
                if (key in setOf("address", "port", "connectiontype", "username", "comment")) keys[key] = line.substringAfter('=').trim()
            }
        }
        end()
        return out.content()
    }

    private fun phoneBookEntry(name: String, keys: Map<String, String>): ListedBbs? {
        val host = keys["address"].orEmpty()
        val address = keys["port"].orEmpty().let { if (it.isEmpty()) host else "$host:$it" }
        val type = keys["connectiontype"].orEmpty().lowercase()
        val note = description(listOf(keys["comment"].orEmpty()))
        return when {
            type == "telnet" -> board(name, telnet = address, description = note)
            type.startsWith("ssh") -> board(name, ssh = address, description = note)?.let {
                if (it.sshUser.isEmpty()) it.copy(sshUser = user(keys["username"].orEmpty())) else it
            }
            else -> null // not said, or a kind RIPley does not have
        }
    }

    // ---- for all of them ----

    private class Address(val host: String, val port: Int, val user: String)

    private fun user(s: String) = s.takeIf { it.length <= BoardBackup.MAX_USER && SafeText.isSafe(it, BoardBackup.MAX_USER) && it.none(Char::isWhitespace) }.orEmpty()

    private val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9._-]{0,251}[A-Za-z0-9.])?")

    /** "host", "host:port", "user@host:port", or ":port" on [sameHost]. Null when any part is not right. */
    private fun address(s: String, defaultPort: Int, sameHost: String = ""): Address? {
        val at = s.substringAfterLast('@')
        val host = at.substringBefore(':').ifEmpty { sameHost }
        val port = if (':' in at) at.substringAfter(':') else defaultPort.toString()
        if (!HOST.matches(host) || port.length !in 1..5 || !port.all { it in '0'..'9' } || port.toInt() !in 1..65535) return null
        // What follows a colon before the @ is a password.
        return Address(host, port.toInt(), if ('@' in s) user(s.substringBefore('@').substringBefore(':')) else "")
    }

    /** Null without one usable address. A bad SSH address is dropped when the Telnet one is good; the reverse is a bad entry. */
    private fun board(
        name: String, telnet: String = "", ssh: String = "", location: String = "", software: String = "",
        nodes: String = "", updated: String = "", description: String = "",
    ): ListedBbs? {
        val t = if (telnet.isEmpty()) null else address(telnet, 23) ?: return null
        val s = if (ssh.isEmpty()) null else address(ssh, 22, t?.host.orEmpty())
        val host = (t ?: s ?: return null).host
        fun line(text: String) = QuickTexts.clean(entities(text).replace('\t', ' ').trim(), ListedBbs.MAX_FIELD)
        return ListedBbs(
            name = line(name).ifBlank { host }, host = host, port = t?.port ?: 0, sshHost = s?.host.orEmpty(), sshPort = s?.port ?: 0,
            sshUser = s?.user.orEmpty(), location = line(location), software = line(software), nodes = nodes, updated = line(updated), description = description,
        )
    }

    /**
     * All the lists as one. An entry with a host and port that an earlier list has fills the gaps of the entry there.
     * Two names for one address in the same list stay two entries: the list says so itself.
     */
    internal fun merge(lists: List<Content>): Content {
        val out = ArrayList<ListedBbs>()
        val seen = HashMap<String, MutableList<Int>>()
        var skipped = 0
        for (list in lists) {
            skipped += list.skipped
            val before = out.size
            for (b in list.boards) {
                val same = seen.getOrPut("${b.host.lowercase().trimEnd('.')}:${if (b.port > 0) b.port else b.sshPort}") { ArrayList(1) }
                val at = same.firstOrNull { out[it].name.equals(b.name, ignoreCase = true) } ?: same.firstOrNull { it < before }
                when {
                    at != null -> out[at] = fill(out[at], b)
                    out.size == MAX_BOARDS -> skipped++
                    else -> { same += out.size; out += b }
                }
            }
        }
        return Content(out, skipped)
    }

    private fun fill(a: ListedBbs, b: ListedBbs): ListedBbs {
        val ssh = if (a.sshPort > 0) a else b
        return a.copy(
            // The long text has its names in capitals.
            name = if (a.name.equals(b.name, ignoreCase = true) && a.name == a.name.uppercase()) b.name else a.name,
            port = if (a.port > 0) a.port else b.port, sshHost = ssh.sshHost, sshPort = ssh.sshPort, sshUser = ssh.sshUser,
            location = a.location.ifEmpty { b.location }, software = a.software.ifEmpty { b.software }, nodes = a.nodes.ifEmpty { b.nodes },
            updated = a.updated.ifEmpty { b.updated }, description = a.description.ifEmpty { b.description },
        )
    }
}
