package com.barelybooting.rip.data

import java.util.Locale

/**
 * #22: the on-device terms gate and the local block list, as pure rules so the JVM tests drive them. Nothing here
 * leaves the phone. A blocked host cannot be connected to until it is unblocked from About.
 */
object Safety {
    /** Raise this when the terms change enough that everyone must accept them again. */
    const val TERMS_VERSION = 1

    /** True until the current terms have been accepted. [acceptedVersion] is 0 when they never were. */
    fun termsNeeded(acceptedVersion: Int): Boolean {
        return acceptedVersion < TERMS_VERSION
    }

    /** The host as stored and compared: trimmed, lower case, without IPv6 brackets or a trailing dot. */
    fun normalizeHost(host: String): String {
        var h = host.trim().lowercase(Locale.ROOT)
        if (h.length >= 2 && h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length - 1)
        return h.trimEnd('.')
    }

    /** True when [host] is on the block list. Only the exact host matches: no subdomains, no suffixes. */
    fun isBlocked(blocked: Set<String>, host: String): Boolean {
        val h = normalizeHost(host)
        return h.isNotEmpty() && h in blocked
    }

    fun block(blocked: Set<String>, host: String): Set<String> {
        val h = normalizeHost(host)
        return if (h.isEmpty()) blocked else blocked + h
    }

    fun unblock(blocked: Set<String>, host: String): Set<String> {
        return blocked - normalizeHost(host)
    }

    enum class Decision { CONNECT, NEEDS_TERMS, BLOCKED }

    /** What happens when the user asks to connect to [host]. */
    fun decide(acceptedVersion: Int, blocked: Set<String>, host: String): Decision {
        return when {
            termsNeeded(acceptedVersion) -> Decision.NEEDS_TERMS
            isBlocked(blocked, host) -> Decision.BLOCKED
            else -> Decision.CONNECT
        }
    }
}
