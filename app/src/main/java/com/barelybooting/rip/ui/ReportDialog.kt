package com.barelybooting.rip.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

const val REPORT_BUTTON_TAG = "session-report"
const val REPORT_EMAIL_TAG = "report-email"
const val REPORT_HOTLINES_TAG = "report-hotlines"
const val REPORT_BLOCK_TAG = "report-block"

/**
 * #22: "Report this board", from a board's menu in the list or from the session screen. It says the operator is the
 * first contact, offers an email draft holding only [host] and [port], links to INHOPE's hotline list and offers
 * blocking. RIPley sends nothing itself.
 */
@Composable
fun ReportDialog(host: String, port: Int, blocked: Boolean, onBlock: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ReportText.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${ReportDraft.clean(host)}:$port", style = MaterialTheme.typography.titleSmall)
                Text(ReportText.OPERATOR)
                Text(ReportText.EMAIL_EXPLAIN)
                Text(ReportText.OWN_BOARD)
                OutlinedButton(
                    onClick = { notice = if (openReportEmail(context, host, port)) null else ReportText.noMailApp(host, port) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(REPORT_EMAIL_TAG),
                ) { Text(ReportText.EMAIL_BUTTON) }
                Text(ReportText.ILLEGAL)
                OutlinedButton(
                    onClick = { notice = if (openHotlines(context)) null else ReportText.NO_BROWSER },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(REPORT_HOTLINES_TAG),
                ) { Text(ReportText.HOTLINES_BUTTON) }
                notice?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (blocked) {
                    Text(ReportText.BLOCKED_NOTE, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(ReportText.BLOCK_EXPLAIN)
                    OutlinedButton(
                        onClick = onBlock,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(REPORT_BLOCK_TAG),
                    ) { Text(ReportText.BLOCK_BUTTON) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(ReportText.CLOSE) } },
    )
}

/** Shown instead of connecting to a blocked host. */
@Composable
fun BlockedDialog(host: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ReportText.BLOCKED_TITLE) },
        text = { Text(ReportText.blockedBody(host)) },
        confirmButton = { TextButton(onClick = onClose) { Text(ReportText.CLOSE) } },
    )
}
