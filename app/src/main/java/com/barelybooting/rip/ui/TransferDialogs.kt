package com.barelybooting.rip.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.TransferState

const val TRANSFER_ACCEPT_TAG = "transfer-accept"
const val TRANSFER_REFUSE_TAG = "transfer-refuse"
const val TRANSFER_SAVE_TAG = "transfer-save"
const val TRANSFER_SKIP_TAG = "transfer-skip"
const val TRANSFER_CANCEL_TAG = "transfer-cancel"
const val TRANSFER_PROGRESS_TAG = "transfer-progress"
const val TRANSFER_CLOSE_TAG = "transfer-close"

/**
 * #9: every step of a file transfer, one dialog at a time. The two system pickers are opened here and only from a
 * button, and they are the only way a file is chosen. This stays composed while a picker covers the app, so its
 * answer is not lost.
 */
@Composable
fun TransferDialogs(vm: SessionViewModel) {
    val state by vm.transfer.collectAsStateWithLifecycle()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.saveTransferTo(uri)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.uploadFrom(uri)
    }
    // A device without a document picker throws here; say so instead of crashing.
    var noPicker by remember { mutableStateOf(false) }
    fun pick(launch: () -> Unit) {
        noPicker = try {
            launch()
            false
        } catch (e: android.content.ActivityNotFoundException) {
            true
        }
    }
    when (val s = state) {
        null -> {}
        is TransferState.Offer -> TransferDialog(
            title = if (s.upload) TransferText.UPLOAD_TITLE else TransferText.DOWNLOAD_TITLE,
            onBack = vm::refuseTransfer,
        ) {
            Text(if (s.upload) TransferText.UPLOAD_BODY else TransferText.DOWNLOAD_BODY)
            if (noPicker) Notice(NO_PICKER)
            Button(
                onClick = { if (s.upload) pick { open.launch(arrayOf("*/*")) } else vm.acceptDownload() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRANSFER_ACCEPT_TAG),
            ) { Text(if (s.upload) TransferText.CHOOSE_UPLOAD else TransferText.RECEIVE) }
            Secondary(TransferText.REFUSE, TRANSFER_REFUSE_TAG, vm::refuseTransfer)
        }
        TransferState.Waiting -> TransferDialog(TransferText.WAITING_TITLE) {
            Text(TransferText.WAITING_BODY)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Secondary(TransferText.CANCEL, TRANSFER_CANCEL_TAG, vm::cancelTransfer)
        }
        is TransferState.File -> TransferDialog(TransferText.FILE_TITLE) {
            Text(TransferText.name(s))
            Text(TransferText.size(s.size))
            TransferText.more(s.filesAfter)?.let { Text(it) }
            Text(TransferText.CAUTION, style = MaterialTheme.typography.bodySmall)
            if (s.tooLarge) Notice(TransferText.tooLarge)
            s.notice?.let { Notice(TransferText.notice(it)) }
            if (noPicker) Notice(NO_PICKER)
            if (!s.tooLarge) {
                Button(
                    onClick = { pick { save.launch(s.name) } },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRANSFER_SAVE_TAG),
                ) { Text(TransferText.SAVE) }
            }
            Secondary(TransferText.SKIP, TRANSFER_SKIP_TAG, vm::skipTransferFile)
            Secondary(TransferText.CANCEL, TRANSFER_CANCEL_TAG, vm::cancelTransfer)
        }
        is TransferState.Running -> TransferDialog(TransferText.runningTitle(s.upload)) {
            Text(s.name)
            val bar = Modifier.fillMaxWidth().testTag(TRANSFER_PROGRESS_TAG).semantics { contentDescription = "Transfer progress" }
            val f = TransferText.fraction(s)
            if (f == null) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = { f }, modifier = bar)
            Text(TransferText.progress(s))
            Text(TransferText.rate(s), style = MaterialTheme.typography.bodySmall)
            Secondary(TransferText.CANCEL, TRANSFER_CANCEL_TAG, vm::cancelTransfer)
        }
        TransferState.Stopping -> TransferDialog(TransferText.STOPPING_TITLE) {
            Text(TransferText.STOPPING_BODY)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is TransferState.Ended -> AlertDialog(
            onDismissRequest = vm::dismissTransfer,
            title = { Text(TransferText.endedTitle(s)) },
            text = { Text(TransferText.endedBody(s), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            confirmButton = {
                TextButton(
                    onClick = vm::dismissTransfer,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TRANSFER_CLOSE_TAG),
                ) { Text(TransferText.OK) }
            },
        )
    }
}

private const val NO_PICKER = "This device has no file picker, so RIPley cannot choose a file."

/** A tap outside never decides anything; Back does only where [onBack] says so. */
@Composable
private fun TransferDialog(title: String, onBack: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = {},
    )
}

@Composable
private fun Secondary(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) { Text(label) }
}

@Composable
private fun Notice(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}
