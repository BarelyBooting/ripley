package com.barelybooting.rip.ui

/**
 * #22: the words of the report screen and the email draft. Plain Kotlin, so the JVM tests check them. The draft holds
 * the board's host name and port and nothing else about the user, the session or the phone.
 */
object ReportText {
    const val TITLE = "Report this board"
    const val OPERATOR =
        "RIPley does not run this board and cannot see, filter or remove what it sends. The board's operator (sysop) " +
            "runs it and is the first person to contact about its content or members."
    const val EMAIL_EXPLAIN =
        "You can also tell us. Your email app opens a draft to hello@barelybooting.com that contains only this " +
            "board's host name and port. You review it and send it yourself. RIPley sends nothing."

    /** Whose desk a report about our own board lands on. The user must be able to know that before writing one. */
    const val OWN_BOARD =
        "Barely Booting BBS is run by the person who makes RIPley. A report about that board goes to that same person."
    const val EMAIL_BUTTON = "Email a report"
    const val ILLEGAL =
        "If the board shows illegal content, report it to the police. For child sexual abuse material, use the " +
            "hotline in your country. INHOPE lists hotlines worldwide."
    const val HOTLINES_BUTTON = "Find a hotline (inhope.org)"

    /** INHOPE's "How to report" page, which leads to each country's hotline. Checked 2026-12-15. */
    const val HOTLINES_URL = "https://www.inhope.org/what-we-do/how-to-report"
    const val BLOCK_EXPLAIN = "Blocking stops RIPley from connecting to this host. You can unblock it under About."
    const val BLOCK_BUTTON = "Block this board"
    const val BLOCKED_NOTE = "This board is blocked."
    const val CLOSE = "Close"
    const val NO_BROWSER = "No app on this phone can open web links. The page is at $HOTLINES_URL"
    const val BLOCKED_TITLE = "Board blocked"

    fun noMailApp(host: String, port: Int): String =
        "No email app is set up on this phone. You can write to ${ReportDraft.TO} from any email account. " +
            "Include the board's host name and port: ${ReportDraft.clean(host)}:$port."

    fun blockedBody(host: String): String =
        "You blocked ${ReportDraft.clean(host)}. To connect to it again, unblock it under About."
}

/** The report email. The user's own email app shows it; nothing is sent until the user sends it. */
object ReportDraft {
    const val TO = "hello@barelybooting.com"
    const val MAILTO = "mailto:hello@barelybooting.com"

    fun subject(host: String, port: Int): String = "RIPley board report: ${clean(host)}:$port"

    fun body(host: String, port: Int): String =
        "I want to report a BBS that I reached with RIPley.\n\n" +
            "Board: ${clean(host)}\n" +
            "Port: $port\n\n" +
            "What I saw on the board (please describe it; do not attach illegal material):\n\n"

    /** The host as it may appear in the draft: letters, digits and . - _ : [ ] only, at most 255 characters. */
    fun clean(host: String): String = host.filter { it.isLetterOrDigit() || it in ".-_:[]" }.take(255)
}
