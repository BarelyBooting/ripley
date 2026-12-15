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
        // STUB (failing-test commit): implemented in the next commit.
        return false
    }

    /** The host as stored and compared: trimmed, lower case, without IPv6 brackets or a trailing dot. */
    fun normalizeHost(host: String): String {
        // STUB (failing-test commit): implemented in the next commit.
        return host
    }

    /** True when [host] is on the block list. Only the exact host matches: no subdomains, no suffixes. */
    fun isBlocked(blocked: Set<String>, host: String): Boolean {
        // STUB (failing-test commit): implemented in the next commit.
        return false
    }

    fun block(blocked: Set<String>, host: String): Set<String> {
        // STUB (failing-test commit): implemented in the next commit.
        return blocked
    }

    fun unblock(blocked: Set<String>, host: String): Set<String> {
        // STUB (failing-test commit): implemented in the next commit.
        return blocked
    }

    enum class Decision { CONNECT, NEEDS_TERMS, BLOCKED }

    /** What happens when the user asks to connect to [host]. */
    fun decide(acceptedVersion: Int, blocked: Set<String>, host: String): Decision {
        // STUB (failing-test commit): implemented in the next commit.
        return Decision.CONNECT
    }
}
