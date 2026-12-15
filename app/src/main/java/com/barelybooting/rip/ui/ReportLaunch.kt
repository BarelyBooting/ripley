package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/*
 * #22: the only two app launches of the report screen. ClosedSurfaceTest allows launches in this file only, and only
 * to these two fixed targets. The email draft carries the board's host name and port (ReportDraft) and nothing else;
 * the user's own email app shows it, and nothing is sent unless the user sends it.
 */

/** Opens a draft report email in the user's email app. False when no email app is set up. */
internal fun openReportEmail(context: Context, host: String, port: Int): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_SENDTO, ReportDraft.MAILTO.toUri())
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(ReportDraft.TO))
            .putExtra(Intent.EXTRA_SUBJECT, ReportDraft.subject(host, port))
            .putExtra(Intent.EXTRA_TEXT, ReportDraft.body(host, port)),
    )
    true
} catch (e: ActivityNotFoundException) {
    false
}

/** Opens INHOPE's page for finding a national hotline in the browser. False when no app can open web links. */
internal fun openHotlines(context: Context): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, ReportText.HOTLINES_URL.toUri()).addCategory(Intent.CATEGORY_BROWSABLE),
    )
    true
} catch (e: ActivityNotFoundException) {
    false
}
