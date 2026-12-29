package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.session.BackupState
import com.barelybooting.rip.session.BackupViewModel
import java.time.LocalDate

const val BACKUP_EXPORT_TAG = "backup-export"
const val BACKUP_IMPORT_TAG = "backup-import"
const val BACKUP_APPLY_TAG = "backup-apply"
const val BACKUP_PREVIEW_TAG = "backup-preview"

/** Board-list backup and restore, in the settings. Both files are chosen in the system picker. */
@Composable
fun BackupSection() {
    val vm: BackupViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    var noPicker by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { if (it != null) vm.exportTo(it) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.readFrom(it) }
    fun pick(launch: () -> Unit) {
        vm.dismiss()
        noPicker = try {
            launch()
            false
        } catch (e: ActivityNotFoundException) {
            true
        }
    }
    val idle = state != BackupState.Working
    Heading(BackupText.TITLE)
    Note(BackupText.EXPLAIN)
    Note(BackupText.NOT_INCLUDED)
    OutlinedButton(
        onClick = { pick { save.launch("ripley-backup-${LocalDate.now()}.txt") } },
        enabled = idle,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BACKUP_EXPORT_TAG),
    ) { Text(BackupText.EXPORT) }
    OutlinedButton(
        // Some pickers forget a file's type, so every file is offered; the reader decides.
        onClick = { pick { open.launch(arrayOf("*/*")) } },
        enabled = idle,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BACKUP_IMPORT_TAG),
    ) { Text(BackupText.IMPORT) }
    val message = when (val s = state) {
        BackupState.Idle, is BackupState.Preview -> if (noPicker) BackupText.NO_PICKER else null
        BackupState.Working -> BackupText.WORKING
        is BackupState.Exported -> BackupText.exported(s)
        is BackupState.Imported -> BackupText.imported(s)
        is BackupState.Failed -> BackupText.failed(s.why)
    }
    message?.let { BackupMessage(it, state is BackupState.Failed || noPicker) }
    (state as? BackupState.Preview)?.let { PreviewDialog(it, onApply = { vm.apply(it) }, onCancel = vm::dismiss) }
}

/** The outcome, scrolled into view: it is the last line of the settings, and it appeared below the edge of the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BackupMessage(text: String, error: Boolean) {
    val here = remember { BringIntoViewRequester() }
    LaunchedEffect(text) {
        withFrameNanos { } // laid out first, or there is nothing to scroll to
        here.bringIntoView()
    }
    Text(
        text,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.bringIntoViewRequester(here).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Everything the file would do, before it does any of it. */
@Composable
internal fun PreviewDialog(p: BackupState.Preview, onApply: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(BackupText.PREVIEW_TITLE) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag(BACKUP_PREVIEW_TAG),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(BackupText.summary(p))
                p.plan.telnetBesideSsh.forEach { Text(BackupText.telnet(it), color = MaterialTheme.colorScheme.error) }
                BackupText.settings(p.settings, p.file.settings)?.let { Text(it) }
                Group("Added", p.plan.added.map(BackupText::board))
                Group("Updated", p.plan.updated.map { (old, new) -> BackupText.update(old, new) })
                Group("Quick texts added", p.quick.added.map { it.text })
                Text(BackupText.KEEPS)
            }
        },
        confirmButton = {
            TextButton(onClick = onApply, modifier = Modifier.heightIn(min = 48.dp).testTag(BACKUP_APPLY_TAG)) { Text(BackupText.APPLY) }
        },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(BackupText.CANCEL) } },
    )
}

@Composable
private fun Group(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
}
