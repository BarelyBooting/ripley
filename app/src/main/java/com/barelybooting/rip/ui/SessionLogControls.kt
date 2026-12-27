package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.LogForm
import com.barelybooting.rip.session.LogState
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.StatusKind
import com.barelybooting.rip.session.StatusText
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

const val SAVE_SESSION_TAG = "save-session"
const val SAVE_SESSION_TEXT_TAG = "save-session-text"
const val SAVE_SESSION_ANSI_TAG = "save-session-ansi"
const val SAVE_SESSION_STOP_TAG = "save-session-stop"
const val SAVE_SESSION_ENDED_TAG = "save-session-ended"

/** Which of the 1.0 session dialogs is open. Held by the terminal screen, so hiding its controls closes none. */
@Stable
class SessionExtras {
    var file by mutableStateOf(false)
    var quick by mutableStateOf(false)
    var edit by mutableStateOf(false)
}

/** "Save session" (which turns into the indicator while a file is written) and "Quick texts", for the session controls. */
@Composable
fun SessionExtraButtons(vm: SessionViewModel, extras: SessionExtras, padding: PaddingValues) {
    val saving by vm.saving.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val s = saving as? LogState.Saving
    TextButton(
        onClick = { extras.file = true },
        enabled = s != null || StatusText.kind(status) == StatusKind.CONNECTED,
        contentPadding = padding,
        colors = if (s == null) {
            ButtonDefaults.textButtonColors()
        } else {
            ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
        },
        modifier = Modifier.testTag(SAVE_SESSION_TAG),
    ) { Text(SessionLogText.button(saving), maxLines = 1) }
    TextButton(
        onClick = { extras.quick = true },
        contentPadding = padding,
        modifier = Modifier.testTag(QUICK_BUTTON_TAG),
    ) { Text(QuickTextWords.BUTTON, maxLines = 1) }
}

/** True while a file is being written, for the button that stays on screen when the controls are hidden. */
@Composable
fun savingNow(vm: SessionViewModel): Boolean {
    val saving by vm.saving.collectAsStateWithLifecycle()
    return saving is LogState.Saving
}

/** Tells the session while the hidden entry is open ([SecretGate][com.barelybooting.rip.session.SecretGate]). */
@Composable
fun ReportMaskedEntry(vm: SessionViewModel, open: Boolean) {
    DisposableEffect(open) {
        vm.maskedEntry(open)
        onDispose { vm.maskedEntry(false) }
    }
}

@Composable
fun SessionExtraDialogs(vm: SessionViewModel, extras: SessionExtras, board: SavedBbs?, atPasswordPrompt: Boolean) {
    val saving by vm.saving.collectAsStateWithLifecycle()
    var noPicker by remember { mutableStateOf(false) }
    // One launcher for each form, because the picker's file type is part of the launcher. Both stay composed while
    // the picker covers the app.
    fun chosen(uri: Uri?, form: LogForm) {
        if (uri != null) vm.startSaving(uri, form)
    }
    val text = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { chosen(it, LogForm.TEXT) }
    val ansi = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { chosen(it, LogForm.ANSI) }
    fun pick(form: LogForm) {
        // The date and nothing about the board, whose name would otherwise end up in other apps' file lists.
        val name = "ripley-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + "." + form.extension
        noPicker = try {
            (if (form == LogForm.TEXT) text else ansi).launch(name)
            extras.file = false
            false
        } catch (e: ActivityNotFoundException) {
            true
        }
    }
    if (extras.file) {
        val s = saving as? LogState.Saving
        AlertDialog(
            onDismissRequest = { extras.file = false },
            title = { Text(SessionLogText.TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s != null) {
                        Text(SessionLogText.saving(s))
                        Button(
                            onClick = { extras.file = false; vm.stopSaving() },
                            enabled = !s.finishing,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SAVE_SESSION_STOP_TAG),
                        ) { Text(SessionLogText.STOP) }
                    } else {
                        Text(SessionLogText.BODY)
                        Text(SessionLogText.NOTE)
                        if (noPicker) Text(SessionLogText.NO_PICKER, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(
                            onClick = { pick(LogForm.TEXT) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SAVE_SESSION_TEXT_TAG),
                        ) { Text(SessionLogText.PLAIN) }
                        Text(SessionLogText.PLAIN_NOTE, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { pick(LogForm.ANSI) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SAVE_SESSION_ANSI_TAG),
                        ) { Text(SessionLogText.ANSI) }
                        Text(SessionLogText.ANSI_NOTE, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { extras.file = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(SessionLogText.CANCEL) }
            },
        )
    }
    if (extras.quick) {
        QuickTextPicker(
            board?.id,
            locked = atPasswordPrompt,
            onSend = vm::sendQuick,
            onEdit = { extras.quick = false; extras.edit = true },
            onClose = { extras.quick = false },
        )
    }
    if (extras.edit) {
        QuickTextEditor(listOfNotNull(board), sessionBoard = board?.id, locked = atPasswordPrompt, onClose = { extras.edit = false })
    }
}

/** How a session file ended, on whatever screen the user is by then: a full phone must not go unnoticed. */
@Composable
fun SessionFileEnded(vm: SessionViewModel) {
    val saving by vm.saving.collectAsStateWithLifecycle()
    val s = saving as? LogState.Ended ?: return
    AlertDialog(
        onDismissRequest = vm::dismissSaving,
        title = { Text(SessionLogText.endedTitle(s)) },
        text = { Text(SessionLogText.endedBody(s), Modifier.testTag(SAVE_SESSION_ENDED_TAG).semantics { liveRegion = LiveRegionMode.Polite }) },
        confirmButton = {
            TextButton(onClick = vm::dismissSaving, modifier = Modifier.heightIn(min = 48.dp)) { Text(SessionLogText.OK) }
        },
    )
}
