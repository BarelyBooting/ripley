package com.barelybooting.rip.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.TransferName
import com.barelybooting.rip.session.TransferState

const val TRANSFER_ACCEPT_TAG = "transfer-accept"
const val TRANSFER_REFUSE_TAG = "transfer-refuse"
const val TRANSFER_SAVE_TAG = "transfer-save"
const val TRANSFER_SKIP_TAG = "transfer-skip"
const val TRANSFER_CANCEL_TAG = "transfer-cancel"
const val TRANSFER_PROGRESS_TAG = "transfer-progress"
const val TRANSFER_CLOSE_TAG = "transfer-close"
const val TRANSFER_BUTTON_TAG = "transfer-button"
const val TRANSFER_MENU_RECEIVE_TAG = "transfer-menu-receive"
const val TRANSFER_MENU_SEND_TAG = "transfer-menu-send"
const val TRANSFER_MENU_CLOSE_TAG = "transfer-menu-close"
const val TRANSFER_PROTOCOL_TAG = "transfer-protocol-"
const val TRANSFER_CONTINUE_TAG = "transfer-continue"
const val TRANSFER_SAVE_ALL_TAG = "transfer-save-all"
const val TRANSFER_BATCH_TAG = "transfer-batch"
const val TRANSFER_KEEP_TAG = "transfer-keep"
const val TRANSFER_DELETE_TAG = "transfer-delete"

/**
 * #9: every step of a file transfer, one dialog at a time. The system pickers are opened here (the folder
 * picker is in FolderPicker) and only from a
 * button, and they are the only way a file is chosen. This stays composed while a picker covers the app, so its
 * answer is not lost.
 */
@Composable
fun TransferDialogs(vm: SessionViewModel) {
    val state by vm.transfer.collectAsStateWithLifecycle()
    // Which of the two save buttons opened the picker.
    var resume by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.saveTransferTo(uri, resume)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.uploadFrom(uris)
    }
    val folder = rememberFolderPicker(vm::saveTransfersIn)
    // Started by hand, from the menu.
    var protocol by rememberSaveable { mutableStateOf(ManualProtocol.YMODEM) }
    val saveXmodem = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.receiveXmodem(uri)
    }
    val sendOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.uploadWith(protocol, listOf(uri))
    }
    val sendMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.uploadWith(protocol, uris)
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
        TransferState.Menu -> TransferDialog(TransferText.MENU_TITLE, onBack = vm::closeTransferMenu) {
            Text(TransferText.MENU_BODY)
            Text(TransferText.MENU_PROTOCOL, style = MaterialTheme.typography.labelMedium)
            Column(Modifier.selectableGroup()) {
                for (p in listOf(ManualProtocol.YMODEM, ManualProtocol.XMODEM_1K, ManualProtocol.XMODEM)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = p == protocol, role = Role.RadioButton, onClick = { protocol = p })
                            .testTag(TRANSFER_PROTOCOL_TAG + p.name),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = p == protocol, onClick = null)
                        Text(TransferText.protocol(p), Modifier.padding(start = 8.dp))
                    }
                }
            }
            Text(TransferText.aboutProtocol(protocol), style = MaterialTheme.typography.bodySmall)
            if (noPicker) Notice(NO_PICKER)
            val batch = protocol == ManualProtocol.YMODEM
            Secondary(TransferText.MENU_RECEIVE, TRANSFER_MENU_RECEIVE_TAG) {
                if (batch) vm.receiveYmodem() else pick { saveXmodem.launch(TransferName.FALLBACK) }
            }
            Secondary(TransferText.MENU_SEND, TRANSFER_MENU_SEND_TAG) {
                pick { if (batch) sendMany.launch(arrayOf("*/*")) else sendOne.launch(arrayOf("*/*")) }
            }
            Secondary(TransferText.CLOSE, TRANSFER_MENU_CLOSE_TAG, vm::closeTransferMenu)
        }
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
                val kept = TransferText.kept(s)
                if (kept != null) {
                    Text(kept)
                    Button(
                        onClick = { resume = true; pick { save.launch(s.name) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRANSFER_CONTINUE_TAG),
                    ) { Text(TransferText.SAVE_CONTINUED) }
                    Secondary(TransferText.SAVE_FRESH, TRANSFER_SAVE_TAG) { resume = false; pick { save.launch(s.name) } }
                } else {
                    Button(
                        onClick = { resume = false; pick { save.launch(s.name) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRANSFER_SAVE_TAG),
                    ) { Text(TransferText.SAVE) }
                }
                if (s.filesAfter > 0) {
                    Secondary(TransferText.SAVE_ALL, TRANSFER_SAVE_ALL_TAG) { pick(folder) }
                    Text(TransferText.SAVE_ALL_NOTE, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (s.canSkip) Secondary(TransferText.SKIP, TRANSFER_SKIP_TAG, vm::skipTransferFile)
            Secondary(TransferText.CANCEL, TRANSFER_CANCEL_TAG, vm::cancelTransfer)
        }
        is TransferState.Running -> TransferDialog(TransferText.runningTitle(s.upload)) {
            Text(s.name)
            val bar = Modifier.fillMaxWidth().testTag(TRANSFER_PROGRESS_TAG).semantics { contentDescription = "Transfer progress" }
            val f = TransferText.fraction(s)
            if (f == null) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = { f }, modifier = bar)
            Text(TransferText.progress(s))
            Text(TransferText.rate(s), style = MaterialTheme.typography.bodySmall)
            TransferText.batch(s)?.let { Text(it, Modifier.testTag(TRANSFER_BATCH_TAG)) }
            TransferText.batchFraction(s)?.let { all ->
                LinearProgressIndicator(
                    progress = { all },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Progress of all files" },
                )
            }
            s.note?.let { Text(TransferText.note(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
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
                if (s.keep != null) {
                    TextButton(
                        onClick = vm::keepPartialDownload,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(TRANSFER_KEEP_TAG),
                    ) { Text(TransferText.KEEP) }
                } else {
                    TextButton(
                        onClick = vm::dismissTransfer,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(TRANSFER_CLOSE_TAG),
                    ) { Text(TransferText.OK) }
                }
            },
            dismissButton = if (s.keep == null) null else ({
                TextButton(
                    onClick = vm::deletePartialDownload,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TRANSFER_DELETE_TAG),
                ) { Text(TransferText.DELETE) }
            }),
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
