package com.barelybooting.rip.transport

import java.io.File
import java.util.Base64

/** One host and port named by a known_hosts entry. A name without a port means 22. */
data class HostAddress(val host: String, val port: Int)

/**
 * One trusted key as the "Trusted SSH host keys" screen shows it (#16). [hosts], [type] and [key] are the line's
 * own fields, byte for byte (read as ISO-8859-1), and together are what removal matches.
 */
data class TrustedKey(val hosts: String, val type: String, val key: String) {
    /** True when the host name is stored only as a hash, so it cannot be shown. */
    val hashed: Boolean get() = hosts.startsWith("|")

    /** Every host and port the line covers; empty for a hashed entry. */
    val addresses: List<HostAddress>
        get() = if (hashed) emptyList() else hosts.split(',').filter { it.isNotEmpty() }.map(::address)

    val fingerprint: String get() = sshFingerprint(Base64.getDecoder().decode(key))

    private fun address(field: String): HostAddress {
        val name = String(field.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        val end = name.lastIndexOf("]:")
        val port = if (name.startsWith("[") && end > 0) name.substring(end + 2).toIntOrNull() else null
        return if (port != null) HostAddress(name.substring(1, end), port) else HostAddress(name, 22)
    }
}

/** What reading known_hosts gave. [Unreadable] is never the same thing as an empty list. */
sealed interface TrustedKeyList {
    /**
     * [unreadableLines] could not be understood; [specialLines] carry a marker such as @revoked. Neither is
     * listed, and removal never touches them.
     */
    data class Loaded(val keys: List<TrustedKey>, val unreadableLines: Int = 0, val specialLines: Int = 0) : TrustedKeyList

    object Unreadable : TrustedKeyList
}

/** Reading and line parsing for the trusted-keys screen. File access goes through [KnownHostsStore]. */
object TrustedKeys {
    private val spaces = Regex("[ \t]+")

    /**
     * The entry on [line] (with or without its line end), or null for blank, comment, marked and malformed lines.
     */
    internal fun entry(line: String): TrustedKey? {
        val f = line.trim().split(spaces)
        if (f.size < 3 || f[0].startsWith("#") || f[0].startsWith("@")) return null
        val blob = runCatching { Base64.getDecoder().decode(f[2]) }.getOrNull()
        return if (blob == null || blob.size < 4) null else TrustedKey(f[0], f[1], f[2])
    }

    fun parse(text: String): TrustedKeyList {
        val keys = LinkedHashSet<TrustedKey>()
        var bad = 0
        var special = 0
        for (line in text.split('\n')) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            val e = entry(t)
            when {
                e != null -> keys += e
                t.startsWith("@") -> special++
                else -> bad++
            }
        }
        // Text in the file but not one entry understood: say "could not read", not "no keys".
        if (keys.isEmpty() && special == 0 && bad > 0) return TrustedKeyList.Unreadable
        return TrustedKeyList.Loaded(keys.toList(), bad, special)
    }

    /** A missing file is an empty list. A file that cannot be read, or that SSH itself cannot parse, is Unreadable. */
    fun read(file: File): TrustedKeyList = try {
        KnownHostsStore.text(file)?.let(::parse) ?: TrustedKeyList.Loaded(emptyList())
    } catch (e: Exception) {
        TrustedKeyList.Unreadable
    }
}
