package com.barelybooting.rip.ui

/** #22: the terms shown before the first connection and under About. Plain Kotlin, so the JVM tests check them. */
object TermsText {
    const val TITLE = "Before you connect"
    const val ABOUT_BUTTON = "Terms of use"
    const val ACCEPT = "I agree"
    const val FULL = "Read the full terms"

    /** Owner ruling 2026-12-14: an adults-only line (the Play listing targets 18 and over). */
    const val ADULTS =
        "RIPley is meant for adults. Boards are run by independent operators, and some show content that is not " +
            "suitable for minors."

    /** The first screen (owner's wording, 2026-12-30). The full terms are one tap away and under About. */
    val short: List<String> = listOf(
        "RIPley connects you to bulletin boards that other people run. We don't run them, and we can't check or " +
            "remove what they show.",
        "RIPley is meant for adults. Some boards show content that is not suitable for minors.",
        "Don't use RIPley for anything illegal, or to harass, threaten or cheat anyone.",
        "You can report or block a board from its menu.",
    )

    /** The full terms. */
    val paragraphs: List<String> = listOf(
        "RIPley is a terminal app for bulletin board systems (BBSes). It connects you to boards that other people " +
            "run. RIPley does not run, host or list any board, and it cannot filter, check or remove what a board sends.",
        "Each board is run by its own operator (sysop). The operator sets the board's rules and is responsible for " +
            "its content and members.",
        ADULTS,
        "Do not use RIPley to share or ask for illegal content, including child sexual abuse material, or to " +
            "harass, threaten or cheat anyone. Follow each board's rules and the law where you live.",
        "Boards may show content you find offensive. If one does, contact its operator first. You can also report " +
            "a board to us or block it, from the board's menu in your list or with Report during a session. Report " +
            "illegal content to the police or to a hotline in your country.",
        "Your answer here, your saved boards and your block list stay on this phone. A report is an email you " +
            "write and send yourself.",
    )
}
