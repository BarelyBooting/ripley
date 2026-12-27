package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import com.barelybooting.rip.sshkey.PublicKeyLine

/*
 * #11: hands the public key line to Android's share sheet, where the user picks the app that gets it. ClosedSurfaceTest
 * and MaskedInputTest allow this one launch in this file alone. It refuses any text that is not exactly RIPley's
 * public key line, so a private key, a password or terminal text cannot leave this way (SshKeyShareTest).
 */

/** False when [line] is not a public key line, or no app takes text. */
internal fun sharePublicKey(context: Context, line: String): Boolean {
    if (!PublicKeyLine.isPublicKeyLine(line)) return false
    return try {
        context.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, line), null),
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
