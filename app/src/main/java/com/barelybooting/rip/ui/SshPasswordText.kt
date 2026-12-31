package com.barelybooting.rip.ui

import com.barelybooting.rip.session.PasswordRequest

/** Words of the SSH password question. It appears only when the server asks for a password. */
object SshPasswordText {
    const val TITLE = "SSH password needed"
    const val LABEL = "SSH password (not saved)"
    const val REFUSED = "The server did not accept that password."

    fun explain(r: PasswordRequest): String = listOfNotNull(
        REFUSED.takeIf { r.retry },
        "${r.host} wants a password for ${r.user} before it lets you in.",
        r.question?.takeIf { it.isNotEmpty() }?.let { "It asks: $it" },
        "RIPley uses it once and never saves it. The BBS may ask for its own login after that.",
    ).joinToString(" ")
}
