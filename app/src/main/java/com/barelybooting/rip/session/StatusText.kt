package com.barelybooting.rip.session

/** How the terminal status line should be styled and announced. */
enum class StatusKind { CONNECTING, CONNECTED, ENDED, FAILED }

/**
 * Wording for connection status. The raw text comes from [com.barelybooting.rip.transport.Connection] and the JVM
 * exception messages behind it, which read badly ("Auth fail", "java.net.ConnectException: ..."). The prefixes
 * "Connected ·" and "Connection ended" are kept as they were, because the device tests and users look for them.
 */
object StatusText {
    private const val ENDED_PREFIX = "Connection ended: "

    fun kind(status: String): StatusKind = when {
        status.startsWith("Connected ·") -> StatusKind.CONNECTED
        status.startsWith("Connecting") || status.startsWith("Dialing") -> StatusKind.CONNECTING
        status == "Remote disconnected" -> StatusKind.ENDED
        status.isEmpty() -> StatusKind.ENDED
        status.startsWith("Offline demo") -> StatusKind.CONNECTED
        else -> StatusKind.FAILED
    }

    /** Rewrites the reason after "Connection ended: " into a sentence a user can act on. Other statuses pass through. */
    fun friendly(status: String): String {
        if (!status.startsWith(ENDED_PREFIX)) return status
        val raw = status.removePrefix(ENDED_PREFIX)
        val lower = raw.lowercase()
        val sentence = when {
            lower.contains("host key changed") ->
                "the server's host key changed and the saved key was kept. No password was sent."
            lower.contains("reject") && lower.contains("hostkey") ->
                "you did not trust the server's host key. No password was sent."
            lower.startsWith("ssh key not accepted") ->
                "the server did not accept your SSH key, or the password if you typed one. Add the public key to your " +
                    "account on that server, or turn off key login for this board."
            lower.contains("no usable ssh key") ->
                "this board logs in with your SSH key, but RIPley has no key it can use. Edit the board to create or " +
                    "import one, or turn off key login."
            lower.contains("auth cancel") ->
                "this server needs an SSH password, and none was given."
            lower.contains("auth fail") ->
                "the server rejected the username or password."
            lower.contains("unknownhost") || lower.contains("unknown host") || lower.contains("name or service not known") ||
                lower.contains("unable to resolve") ->
                "the host name could not be found. Check the address."
            lower.contains("econnrefused") || lower.contains("connection refused") ->
                "the server refused the connection. Check the host and port."
            lower.contains("timeout") || lower.contains("timed out") ->
                "the server did not answer in time."
            lower.contains("unreachable") || lower.contains("enetunreach") ->
                "there is no network route to the server. Check your connection."
            else -> return status
        }
        return ENDED_PREFIX + sentence + " (" + raw + ")"
    }
}
