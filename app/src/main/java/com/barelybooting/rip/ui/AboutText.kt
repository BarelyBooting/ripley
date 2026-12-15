package com.barelybooting.rip.ui

/**
 * The About text. Plain Kotlin with no Android or Compose dependency, so the JVM tests can check
 * it. Owner rulings D-013 and D-018 (docs/DECISIONS.md) set the required content:
 *   - historical RIPscrip and TeleGrafix attribution, with TeleGrafix's own notice quoted word for word;
 *   - an independent-implementation and non-affiliation statement;
 *   - no claim of current ownership of historical marks.
 */
object AboutText {
    const val TITLE = "RIPley: Retro BBS Terminal"

    /** Non-affiliation statement (required by D-018). */
    const val NON_AFFILIATION =
        "RIPley is an independent implementation and is not affiliated with or endorsed by TeleGrafix Communications, Inc."

    /** No-ownership statement (required by D-018). */
    const val NO_OWNERSHIP =
        "RIPley claims no current ownership of RIPscrip, RIPaint, RIPdraw, RIPterm, or any other TeleGrafix mark."

    /** TeleGrafix's own trademark sentence, quoted word for word from RIPscrip 1.54. */
    const val TELEGRAFIX_TRADEMARK =
        "RIPscrip, RIPaint, RIPdraw, and RIPterm are trademarks of TeleGrafix Communications, Inc."

    /** TeleGrafix's own licence and copyright sentences, quoted word for word from RIPscrip 1.54. */
    const val TELEGRAFIX_LICENCE =
        "The RIPscrip language is made publicly available and is freely licensed by TeleGrafix Communications, Inc. " +
            "By freely licensed, we mean that the language can be used in the creation of other products. " +
            "It does not mean that RIPscrip is public domain. TeleGrafix maintains the copyright of the RIPscrip language."

    /** TeleGrafix's own usage sentence, quoted word for word from RIPscrip 1.54. */
    const val TELEGRAFIX_USAGE =
        "If you make a product that uses RIPscrip, you must state in your program's \"About Box\" and " +
            "documentation that this product uses RIPscrip and the trademark statement."

    /** RIPley's privacy policy (#21). Opened in the browser only when the user taps the link in About. */
    const val PRIVACY_POLICY_URL = "https://barelybooting.com/ripley/privacy/"
    const val PRIVACY_POLICY_LABEL = "Privacy policy"
    const val PRIVACY_POLICY_NOTE = "Opens barelybooting.com/ripley/privacy in your browser."
    const val PRIVACY_POLICY_NO_BROWSER = "No app on this phone can open web links. The policy is at $PRIVACY_POLICY_URL"

    /** The About box paragraphs, in display order. */
    val paragraphs: List<String> = listOf(
        "RIPley is open source under the MIT License. Copyright (c) 2026 Tony Atkins.",
        "This product uses RIPscrip, a graphics protocol language published by TeleGrafix Communications, Inc. " +
            "as the RIPscrip Graphics Protocol Specification, Revision 1.54 (1993).",
        NON_AFFILIATION,
        NO_OWNERSHIP,
        "TeleGrafix's notice, quoted word for word from RIPscrip 1.54 Section \"Use of the RIPscrip Language\":",
        TELEGRAFIX_LICENCE,
        TELEGRAFIX_TRADEMARK + " " + TELEGRAFIX_USAGE,
        "The name RIPley does not use RIPterm, RIPaint or RIPdraw.",
        "Terminal rendering uses RIPlib, released under the MIT License, copyright (c) 2026 SimVU (Brad Hawthorne). " +
            "The full license texts are listed below.",
        "Text drawing uses stand-in fonts under their own licenses: Dominus (SIL Open Font License 1.1) and " +
            "Atlas 286 (MIT) for bitmap text, and stroke fonts converted from the Hershey vector fonts. " +
            "Historical BGI fonts and TeleGrafix icons are not included.",
        "The SSH connection uses JSch (BSD-style license, with JZlib and jBCrypt) and Bouncy Castle (MIT License). " +
            "AndroidX, Jetpack Compose and the Kotlin libraries are under the Apache License 2.0. " +
            "Their notices are in the license list below.",
    )

    /** The full About text as one string (what the tests inspect). */
    fun fullText(): String = paragraphs.joinToString("\n\n")

    /**
     * The required statements that [text] does not contain. An empty list means the text carries
     * every required statement. A checker that can fail is what the test relies on.
     */
    fun missingStatements(text: String): List<String> =
        listOf(NON_AFFILIATION, NO_OWNERSHIP, TELEGRAFIX_TRADEMARK).filterNot { text.contains(it) }
}
