package com.barelybooting.rip.data

import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.ConnectForm
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.TermSize
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * The board list, quick texts and app settings as one text file the user keeps, and back again.
 *
 * It has no passwords, SSH key or trusted host keys, because none of the three lists it is made from holds any
 * (BoardBackupTest). It also leaves out when a board was last used, and which boards log in with the SSH key: that
 * key is not in the file, and a file must not decide where it is offered.
 *
 * A file that comes in is somebody else's until shown otherwise. It is read strictly: one thing out of place and
 * nothing of it is used. It can add boards and update ones that match in host, port, protocol and username, and can
 * do nothing else: no deleting, and an SSH board never turns into a Telnet one.
 */
object BoardBackup {
    const val HEADER = "ripley-backup 1"
    const val MAX_BYTES = 1024 * 1024
    const val MAX_BOARDS = 500
    /** All boards together. The preview shows every one of them. */
    const val MAX_QUICK = 500
    const val MAX_NAME = 60
    const val MAX_HOST = 253
    const val MAX_USER = 100
    const val MAX_HANDLE = 40

    /** [leftOut]: boards and quick texts that break a limit of the format and are not in [text]. */
    class Export(val text: String, val boards: Int, val quickTexts: Int, val leftOut: Int)

    /** What a file holds. Board ids and the board of a quick text are only numbers within the file. */
    class Content(val boards: List<SavedBbs>, val quickTexts: List<QuickText>, val settings: AppSettings)

    // ---- out ----

    fun export(boards: List<SavedBbs>, quick: List<QuickText>, settings: AppSettings): Export {
        val number = HashMap<String, String>()
        val lines = ArrayList<List<String>>()
        lines += listOf("setting", "sound", flag(settings.sound))
        lines += listOf("setting", "theme", settings.theme.name)
        lines += listOf("setting", "font", settings.font.name)
        // Only when they differ from the default: RIPley 1.0.6 and older refuse a file with settings they do not know.
        if (settings.speed != ModemSpeed.FULL) lines += listOf("setting", "speed", settings.speed.name)
        if (settings.dialSound) lines += listOf("setting", "dial", flag(true))
        for (b in boards) {
            val f = listOf(
                "board", (number.size + 1).toString(), QuickTexts.clean(b.name.trim(), MAX_NAME), b.host, b.port.toString(),
                if (b.ssh) "ssh" else "telnet", b.graphics.name, if (b.ssh) b.sshUser else "",
                QuickTexts.clean(b.bbsHandle.trim(), MAX_HANDLE), flag(b.favourite), b.size.name, b.charset.name,
            )
            if (number.size == MAX_BOARDS || board(f) == null) continue
            number[b.id] = f[1]
            lines += f
        }
        var texts = 0
        for (q in quick) {
            val f = listOf("quick", if (q.boardId == null) "" else number[q.boardId] ?: continue, q.label, q.text, flag(q.enter))
            if (texts == MAX_QUICK || quickText(f, "") == null) continue
            lines += f
            texts++
        }
        lines += listOf("end", number.size.toString(), texts.toString())
        val body = lines.joinToString("") { f -> f.joinToString("\t", transform = SavedBbsCodec::esc) + "\n" }
        return Export(HEADER + "\n" + body, number.size, texts, boards.size - number.size + quick.size - texts)
    }

    private fun flag(b: Boolean) = if (b) "1" else "0"

    // ---- in ----

    /** Null when [bytes] is not a complete, well-formed backup within the limits. */
    fun read(bytes: ByteArray): Content? {
        if (bytes.size > MAX_BYTES) return null
        val text = try {
            // Reports bad bytes instead of replacing them.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            return null
        }
        if (!text.startsWith(HEADER + "\n") || !text.endsWith("\n")) return null
        val boards = ArrayList<SavedBbs>()
        val quick = ArrayList<QuickText>()
        val settings = HashMap<String, String>()
        val lines = text.substring(HEADER.length + 1, text.length - 1).split('\n')
        for ((i, line) in lines.withIndex()) {
            val raw = line.split('\t')
            val f = raw.map(SavedBbsCodec::unesc)
            // One way to write each value, so nothing hides behind an odd escape.
            if (f.map(SavedBbsCodec::esc) != raw) return null
            when (f[0]) {
                "setting" -> if (f.size != 3 || settings.put(f[1], f[2]) != null) return null
                "board" -> {
                    val b = board(f) ?: return null
                    if (b.id != (boards.size + 1).toString() || boards.size == MAX_BOARDS) return null
                    boards += b
                }
                "quick" -> {
                    val q = quickText(f, "q${quick.size}") ?: return null
                    if (q.boardId != null && boards.none { it.id == q.boardId } || !QuickTexts.room(quick, q.boardId) ||
                        quick.size == MAX_QUICK
                    ) {
                        return null
                    }
                    quick += q
                }
                // Last, once, and right: a file that was cut short is not used.
                "end" -> return if (i == lines.lastIndex && f == listOf("end", boards.size.toString(), quick.size.toString())) {
                    settings(settings)?.let { Content(boards, quick, it) }
                } else {
                    null
                }
                else -> return null
            }
        }
        return null
    }

    private fun bool(s: String): Boolean? = when (s) { "1" -> true; "0" -> false; else -> null }

    private inline fun <reified T : Enum<T>> named(s: String): T? = enumValues<T>().firstOrNull { it.name == s }

    private fun settings(m: Map<String, String>): AppSettings? {
        val always = setOf("sound", "theme", "font")
        if (!m.keys.containsAll(always) || (m.keys - always - setOf("speed", "dial")).isNotEmpty()) return null
        return AppSettings(bool(m.getValue("sound")) ?: return null, named<AppTheme>(m.getValue("theme")) ?: return null, named<TerminalFont>(m.getValue("font")) ?: return null,
            speed = m["speed"]?.let { named<ModemSpeed>(it) ?: return null } ?: ModemSpeed.FULL,
            dialSound = m["dial"]?.let { bool(it) ?: return null } ?: false,
        )
    }

    private fun board(f: List<String>): SavedBbs? {
        if (f.size != 12) return null
        val limits = listOf(4, MAX_NAME, MAX_HOST, 5, 6, 20, MAX_USER, MAX_HANDLE, 1, 20, 20)
        if (limits.withIndex().any { (i, max) -> !SafeText.isSafe(f[i + 1], max) }) return null
        val ssh = when (f[5]) { "ssh" -> true; "telnet" -> false; else -> return null }
        val graphics = named<GraphicsMode>(f[6]) ?: return null
        // The rules of the connect form, and nothing it would have trimmed.
        val p = ConnectForm.validate(f[3], f[4], f[7], ssh, graphics).profile ?: return null
        if (p.host != f[3] || p.port != f[4] || p.user != f[7] || (!ssh && f[7].isNotEmpty())) return null
        return SavedBbs(
            id = f[1], name = f[2], host = f[3], port = p.port.toInt(), ssh = ssh, graphics = graphics, sshUser = f[7],
            bbsHandle = f[8], favourite = bool(f[9]) ?: return null,
            size = named<TermSize>(f[10]) ?: return null, charset = named<Charset>(f[11]) ?: return null,
        )
    }

    private fun quickText(f: List<String>, id: String): QuickText? {
        if (f.size != 5) return null
        val q = QuickTexts.make(id, f[2], f[3], bool(f[4]) ?: return null, f[1].ifEmpty { null }) ?: return null
        return if (q.label == f[2] && q.text == f[3] && SafeText.isSafe(q.label + q.text, QuickTexts.MAX_LABEL + QuickTexts.MAX_TEXT)) q else null
    }

    // ---- together ----

    /**
     * What an import does to the board list. [unchanged] boards are in both already. [telnetBesideSsh]: Telnet boards it
     * adds for a host that is saved with SSH here, which the preview points out.
     */
    class Plan(
        val boards: List<SavedBbs>,
        val added: List<SavedBbs>,
        val updated: List<Pair<SavedBbs, SavedBbs>>,
        val unchanged: Int,
        val telnetBesideSsh: List<SavedBbs>,
        /** The board's number in the file to its id here. */
        val ids: Map<String, String>,
    )

    /** Null when the list would grow past [MAX_BOARDS]. */
    fun plan(current: List<SavedBbs>, file: Content, newId: () -> String): Plan? {
        val result = current.toMutableList()
        val free = current.indices.toMutableSet()
        val added = ArrayList<SavedBbs>()
        val updated = ArrayList<Pair<SavedBbs, SavedBbs>>()
        val ids = HashMap<String, String>()
        for (b in file.boards) {
            // The same endpoint can be saved twice under two names, so each entry here is matched once, by name first.
            val same = free.filter { current[it].sameEndpoint(b) }
            val at = same.firstOrNull { current[it].name == b.name } ?: same.firstOrNull()
            if (at == null) {
                val n = b.copy(id = newId())
                ids[b.id] = n.id
                added += n
                result += n
                continue
            }
            free -= at
            val old = current[at]
            ids[b.id] = old.id
            // Only these. Host, port, protocol, username, key login and the last connect stay what they are here.
            val new = old.copy(
                name = b.name, graphics = b.graphics, bbsHandle = b.bbsHandle, favourite = b.favourite, size = b.size, charset = b.charset,
            )
            if (new != old) {
                updated += old to new
                result[at] = new
            }
        }
        if (added.isNotEmpty() && result.size > MAX_BOARDS) return null
        // "bbs.example.com." with its closing dot is the same host.
        fun name(b: SavedBbs) = b.host.trimEnd('.').lowercase()
        val ssh = result.filter { it.ssh }.map(::name).toSet()
        val telnet = added.filter { !it.ssh && name(it) in ssh }
        return Plan(result, added, updated, file.boards.size - added.size - updated.size, telnet, ids)
    }

    class QuickPlan(val texts: List<QuickText>, val added: List<QuickText>, val noRoom: Int)

    /** Adds the file's quick texts that are not here yet. Changes and removes none. */
    fun planQuick(current: List<QuickText>, file: Content, ids: Map<String, String>, newId: () -> String): QuickPlan {
        var list = current
        val added = ArrayList<QuickText>()
        var noRoom = 0
        for (q in file.quickTexts) {
            val n = q.copy(id = "", boardId = q.boardId?.let(ids::getValue))
            if (list.any { it.copy(id = "") == n }) continue
            if (!QuickTexts.room(list, n.boardId)) { noRoom++; continue }
            val entry = n.copy(id = newId())
            added += entry
            list = list + entry
        }
        return QuickPlan(list, added, noRoom)
    }
}
