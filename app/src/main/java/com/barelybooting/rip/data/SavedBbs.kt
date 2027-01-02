package com.barelybooting.rip.data

import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.session.TermSize

/**
 * One saved BBS on the home screen. There is deliberately no password, key or secret field here: nothing secret is
 * ever stored in a profile, so nothing secret can reach the profile file, a backup or an export
 * (SavedBbsTest.savedBbs_hasNoSecretField pins this). Phase 2 auth (docs/ux/PHASE2-AUTH.md) keeps secrets elsewhere:
 * [appIdentity] only says that this board logs in with the app's SSH key, which SshKeyVault holds.
 *
 * Host keys stay bound to host:port in known_hosts exactly as before; a profile never carries or overrides one.
 */
data class SavedBbs(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val ssh: Boolean,
    val graphics: GraphicsMode,
    /** SSH login name. Empty for Telnet. */
    val sshUser: String = "",
    /** Optional BBS handle, shown as a reminder only. It is never typed for the user (phase 1). */
    val bbsHandle: String = "",
    val favourite: Boolean = false,
    /** Epoch milliseconds of the last connect from this profile, or 0 when never connected. */
    val lastConnectedMs: Long = 0L,
    /** #11: SSH login with the app's key instead of a password prompt. Always false for Telnet once connected. */
    val appIdentity: Boolean = false,
    val size: TermSize = TermSize.S80X25,
    val charset: Charset = Charset.CP437,
) {
    /** Name shown in the list: the friendly name, or host:port when none was given. */
    val displayName: String get() = name.ifBlank { if (port == defaultPort(ssh)) host else "$host:$port" }

    /** The connection request the session layer takes. The password is never part of it. */
    fun toProfile(): Profile = Profile(host, port.toString(), if (ssh) sshUser else "", ssh, graphics, ssh && appIdentity, size, charset)

    /** Same endpoint and login: used to update an entry instead of adding a duplicate. */
    fun sameEndpoint(o: SavedBbs): Boolean =
        host.equals(o.host, ignoreCase = true) && port == o.port && ssh == o.ssh && (!ssh || sshUser == o.sshUser)

    /** Same host, port and protocol, whoever logs in. */
    fun sameLine(o: SavedBbs): Boolean = host.equals(o.host, ignoreCase = true) && port == o.port && ssh == o.ssh

    /** Telnet is not private: RIPley says so once for each board, before its first call. */
    val asksAboutTelnet: Boolean get() = !ssh && lastConnectedMs <= 0

    companion object {
        fun defaultPort(ssh: Boolean) = if (ssh) 22 else 23
    }
}

/** How the home list is grouped. Favourites are pinned on top. */
enum class BbsSection(val title: String) { FAVOURITES("Favorites"), RECENT("Recent"), SAVED("Saved") }

/** Pure list rules for the home screen, so the JVM tests can check them. */
object SavedBbsList {
    /** Favourites (by name), then recently used (newest first), then never-used (by name). */
    fun sections(list: List<SavedBbs>): List<Pair<BbsSection, List<SavedBbs>>> {
        val byName = compareBy<SavedBbs, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }
        val fav = list.filter { it.favourite }.sortedWith(byName)
        val recent = list.filter { !it.favourite && it.lastConnectedMs > 0 }.sortedByDescending { it.lastConnectedMs }
        val rest = list.filter { !it.favourite && it.lastConnectedMs <= 0 }.sortedWith(byName)
        return listOf(BbsSection.FAVOURITES to fav, BbsSection.RECENT to recent, BbsSection.SAVED to rest)
            .filter { it.second.isNotEmpty() }
    }

    /** Adds [entry], or replaces the entry with the same id. */
    fun upsert(list: List<SavedBbs>, entry: SavedBbs): List<SavedBbs> =
        if (list.any { it.id == entry.id }) list.map { if (it.id == entry.id) entry else it } else list + entry

    /** Adds [entry], unless an entry with its host, port and protocol is there. */
    fun add(list: List<SavedBbs>, entry: SavedBbs): List<SavedBbs> = if (list.any { it.sameLine(entry) }) list else list + entry

    /** The saved entries on any of [lines], the ways to connect to one board of a list. */
    fun on(list: List<SavedBbs>, lines: List<SavedBbs>): List<SavedBbs> = list.filter { s -> lines.any(s::sameLine) }

    /** SSH needs a username, so such an entry goes through the editor. */
    fun canAdd(entry: SavedBbs): Boolean = !entry.ssh || entry.sshUser.isNotEmpty()

    /**
     * The star of a board in a list. Unpins it when it is pinned, on all of its [lines]. Otherwise pins the saved
     * entry, or adds the first line, pinned, when none is saved.
     */
    fun toggleFavourite(list: List<SavedBbs>, lines: List<SavedBbs>): List<SavedBbs> {
        val saved = on(list, lines)
        return when {
            saved.any { it.favourite } -> list.map { if (it in saved) it.copy(favourite = false) else it }
            saved.isNotEmpty() -> toggleFavourite(list, saved.first().id)
            else -> list + lines.take(1).filter(::canAdd).map { it.copy(favourite = true) }
        }
    }

    fun delete(list: List<SavedBbs>, id: String): List<SavedBbs> = list.filterNot { it.id == id }

    fun toggleFavourite(list: List<SavedBbs>, id: String): List<SavedBbs> =
        list.map { if (it.id == id) it.copy(favourite = !it.favourite) else it }

    fun markConnected(list: List<SavedBbs>, id: String, nowMs: Long): List<SavedBbs> =
        list.map { if (it.id == id) it.copy(lastConnectedMs = nowMs) else it }

    /**
     * A new, unsaved entry that is connected straight away: if a saved entry has the same endpoint and login, that
     * entry is reused (its name and favourite are kept unless a name was typed), so repeated quick connects do not
     * fill the list with copies.
     */
    fun resolveNew(list: List<SavedBbs>, entry: SavedBbs): SavedBbs {
        val existing = list.firstOrNull { it.sameEndpoint(entry) } ?: return entry
        return entry.copy(
            id = existing.id,
            name = entry.name.ifBlank { existing.name },
            favourite = existing.favourite || entry.favourite,
            bbsHandle = entry.bbsHandle.ifBlank { existing.bbsHandle },
            lastConnectedMs = existing.lastConnectedMs,
        )
    }
}

/**
 * Text form of the profile list (schema 2), stored as one DataStore string. Plain Kotlin, no org.json, so the
 * JVM tests run it. One record per line, fields separated by tabs, each field percent-escaped.
 * Unknown graphics names fall back to the default; a malformed line is skipped, never the whole list.
 * Fields after the tenth may be missing, and older versions ignore them: key login (0.9.2, #11), screen size and
 * text encoding (1.0).
 */
object SavedBbsCodec {
    const val HEADER = "ripley-profiles 2"
    private const val FIELDS = 10

    fun encode(list: List<SavedBbs>): String = buildString {
        append(HEADER).append('\n')
        for (b in list) {
            append(
                listOf(
                    b.id, b.name, b.host, b.port.toString(), if (b.ssh) "ssh" else "telnet", b.graphics.name,
                    b.sshUser, b.bbsHandle, if (b.favourite) "1" else "0", b.lastConnectedMs.toString(),
                    if (b.ssh && b.appIdentity) "1" else "0", b.size.name, b.charset.name,
                ).joinToString("\t") { esc(it) },
            ).append('\n')
        }
    }

    fun decode(text: String?): List<SavedBbs> {
        if (text.isNullOrEmpty()) return emptyList()
        val lines = text.split('\n')
        if (lines.first() != HEADER) return emptyList()
        return lines.drop(1).filter { it.isNotEmpty() }.mapNotNull(::decodeLine)
    }

    private fun decodeLine(line: String): SavedBbs? {
        val f = line.split('\t').map(::unesc)
        if (f.size < FIELDS) return null
        val port = f[3].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (f[0].isEmpty() || f[2].isEmpty()) return null
        val ssh = when (f[4]) { "ssh" -> true; "telnet" -> false; else -> return null }
        return SavedBbs(
            id = f[0], name = f[1], host = f[2], port = port, ssh = ssh,
            graphics = GraphicsMode.entries.firstOrNull { it.name == f[5] } ?: GraphicsMode.RIP_154,
            sshUser = f[6], bbsHandle = f[7], favourite = f[8] == "1", lastConnectedMs = f[9].toLongOrNull() ?: 0L,
            appIdentity = ssh && f.getOrNull(FIELDS) == "1",
            size = TermSize.entries.firstOrNull { it.name == f.getOrNull(FIELDS + 1) } ?: TermSize.S80X25,
            charset = Charset.entries.firstOrNull { it.name == f.getOrNull(FIELDS + 2) } ?: Charset.CP437,
        )
    }

    internal fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '%' -> append("%25"); '\t' -> append("%09"); '\n' -> append("%0A"); '\r' -> append("%0D")
            else -> append(c)
        }
    }

    internal fun unesc(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val code = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (code != null) { out.append(code.toChar()); i += 3; continue }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }
}

/** rc3 to schema 2: the single saved connection becomes the first saved BBS. */
object ProfileMigration {
    fun fromLegacy(legacy: Profile?, id: String, nowMs: Long): List<SavedBbs> {
        if (legacy == null || legacy.host.isBlank()) return emptyList()
        val port = legacy.port.toIntOrNull()?.takeIf { it in 1..65535 } ?: SavedBbs.defaultPort(legacy.ssh)
        return listOf(
            SavedBbs(
                id = id, name = "", host = legacy.host, port = port, ssh = legacy.ssh, graphics = legacy.graphics,
                sshUser = if (legacy.ssh) legacy.user else "", lastConnectedMs = nowMs,
            ),
        )
    }
}
