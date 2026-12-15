package com.barelybooting.rip.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

const val TERMS_TAG = "terms-screen"
const val TERMS_ACCEPT_TAG = "terms-accept"

/**
 * #22: the terms, shown in place of the home screen until they are accepted, so no connection (and no demo) can start
 * first. There is no skip: Back leaves the app, as on the home screen. Acceptance is stored on the phone only.
 */
@Composable
fun TermsScreen(onAccept: () -> Unit) {
    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag(TERMS_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(TermsText.TITLE, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        TermsText.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth()) }
        Text(TermsText.LATER, style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = onAccept,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TERMS_ACCEPT_TAG),
        ) { Text(TermsText.ACCEPT) }
    }
}

/** The same terms under About, read only. */
@Composable
fun TermsDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(TermsText.ABOUT_BUTTON) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TermsText.paragraphs.forEach { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(ReportText.CLOSE) } },
    )
}
