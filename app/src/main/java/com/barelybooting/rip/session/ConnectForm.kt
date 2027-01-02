package com.barelybooting.rip.session

/** The connect form fields that can be wrong, in the order the form shows them. */
enum class FormField { HOST, PORT, USER }

/** Outcome of validating the connect form. [profile] is non-null exactly when every field is valid. */
data class ConnectFormResult(
    val profile: Profile?,
    val hostError: String?,
    val portError: String?,
    val userError: String?,
) {
    /** The first invalid field in form order, or null when the form is valid. */
    val firstInvalid: FormField?
        get() = when {
            hostError != null -> FormField.HOST
            portError != null -> FormField.PORT
            userError != null -> FormField.USER
            else -> null
        }
}

/** An address as people share it. Null means the text did not say. */
data class BoardAddress(val host: String, val port: String?, val ssh: Boolean?)

/** Pure form rules, so the Connect button's behaviour can be tested without a device. */
object ConnectForm {
    const val HOST_ERROR = "Enter a hostname or IP address"
    const val PORT_ERROR = "1–65535"
    const val USER_ERROR = "Required for SSH"
    const val SUMMARY_ERROR = "Not connected: check the highlighted fields."
    const val SAVE_ERROR = "Not saved: check the highlighted fields."

    /** The line beside the buttons when a field is wrong, for Connect or for Save. */
    fun summaryError(saving: Boolean): String = if (saving) SAVE_ERROR else SUMMARY_ERROR

    fun validate(
        host: String,
        port: String,
        user: String,
        ssh: Boolean,
        graphics: GraphicsMode,
        size: TermSize = TermSize.S80X25,
        charset: Charset = Charset.CP437,
    ): ConnectFormResult {
        val h = host.trim()
        val p = port.toIntOrNull()
        val u = user.trim()
        val portError = if (p == null || p !in 1..65535) PORT_ERROR else null
        val hostError = if (h.isEmpty() || h.length > 253 || h.any { it.isWhitespace() || it == '/' } || h.count { it == ':' } == 1) HOST_ERROR else null
        val userError = if (ssh && u.isEmpty()) USER_ERROR else null
        val profile = if (portError == null && hostError == null && userError == null && p != null) {
            Profile(h, p.toString(), u, ssh, graphics, size = size.allowedWith(graphics), charset = charset)
        } else {
            null
        }
        return ConnectFormResult(profile, hostError, portError, userError)
    }

    /**
     * Reads "host:port", "telnet://host:port" and "ssh://host:port", the port being optional, into the form's fields.
     * An IPv6 address needs brackets before a port. Null when the text is none of these; [validate] then says so.
     */
    fun parseAddress(text: String): BoardAddress? {
        val t = text.trim()
        val scheme = t.substringBefore("://", "").lowercase(java.util.Locale.ROOT)
        val ssh = when {
            "://" !in t -> null
            scheme == "telnet" -> false
            scheme == "ssh" -> true
            else -> return null
        }
        val rest = if (ssh == null) t else t.substringAfter("://").removeSuffix("/")
        val host: String
        val port: String?
        if (rest.startsWith("[")) {
            host = rest.substring(1).substringBefore("]", "")
            val after = rest.substringAfter("]")
            if (':' !in host || (after.isNotEmpty() && !after.startsWith(":"))) return null
            port = after.drop(1).ifEmpty { null }
        } else if (rest.count { it == ':' } == 1) {
            host = rest.substringBefore(":")
            port = rest.substringAfter(":").ifEmpty { null }
        } else {
            host = rest // a name, or IPv6 with no port
            port = null
        }
        if (host.isEmpty() || host.any { it.isWhitespace() || it in "/@[]" }) return null
        if (port != null && (port.length > 5 || port.any { it !in '0'..'9' } || port.toInt() !in 1..65535)) return null
        return BoardAddress(host, port, ssh)
    }

    /** One line under the closed Advanced header, so saved non-default settings stay visible. */
    fun advancedSummary(
        graphics: GraphicsMode,
        handle: String,
        size: TermSize = TermSize.S80X25,
        charset: Charset = Charset.CP437,
    ): String {
        val g = when (graphics) {
            GraphicsMode.RIP_154 -> "RIP 1.54 graphics"
            GraphicsMode.RIP_20 -> "RIP 2.0 graphics"
            GraphicsMode.RIP_20X -> "RIP 2.0 graphics with extras (unofficial)"
            GraphicsMode.SIXEL -> "ANSI with Sixel pictures"
            GraphicsMode.ANSI_ONLY -> "ANSI only"
        }
        val s = size.allowedWith(graphics)
        return listOfNotNull(
            g,
            s.label.takeIf { s != TermSize.S80X25 },
            charset.label.takeIf { charset != Charset.CP437 },
            "handle reminder set".takeIf { handle.isNotBlank() },
        ).joinToString(", ")
    }

    /** Under the size choice, so a greyed-out size explains itself. */
    const val SIZE_NOTE = "RIP screens are always 80 x 25. The larger sizes need ANSI only. Pinch to zoom if the text is too small."
    const val CHARSET_NOTE = "Most boards use the classic BBS characters. Choose UTF-8 if accents or line drawings show as odd letters."

    /** What TalkBack says for a size: "80 x 25" is read as a sum by some voices. */
    fun sizeDescription(size: TermSize): String = "${size.cols} columns by ${size.rows} lines"

    /**
     * The port after the protocol changes. An empty port or the other protocol's default (22 for SSH, 23 for Telnet)
     * follows the new protocol; any other port was chosen on purpose and is kept.
     */
    fun portAfterProtocolSwitch(port: String, toSsh: Boolean): String =
        if (port.trim() in listOf("22", "23", "")) (if (toSsh) "22" else "23") else port

    /**
     * True while the form still holds the values it starts with. The saved profile may be loaded into it only then,
     * so a late DataStore load can never overwrite anything the user has chosen or typed (D-011 C2). The protocol
     * and graphics choices count: the first version of this check ignored them. So do the screen size and encoding.
     */
    fun isUntouched(
        ssh: Boolean,
        host: String,
        port: String,
        user: String,
        graphics: GraphicsMode,
        size: TermSize = TermSize.S80X25,
        charset: Charset = Charset.CP437,
    ): Boolean =
        !ssh && host.isEmpty() && user.isEmpty() && port == "23" && graphics == GraphicsMode.RIP_154 &&
            size == TermSize.S80X25 && charset == Charset.CP437
}
