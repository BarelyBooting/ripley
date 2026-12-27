package com.barelybooting.rip.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.data.QuickText
import com.barelybooting.rip.data.QuickTexts
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.SettingsViewModel

const val QUICK_BUTTON_TAG = "quick-texts-button"
const val QUICK_ITEM_TAG = "quick-text-item"
const val QUICK_REFUSED_TAG = "quick-texts-refused"
const val QUICK_EDIT_TAG = "quick-texts-edit"
const val QUICK_ADD_TAG = "quick-text-add"
const val QUICK_FIELD_TAG = "quick-text-field"
const val QUICK_SAVE_TAG = "quick-text-save"

/**
 * During a session: tap one to send it. While the board asks for a password ([locked]) nothing here can be sent or
 * written down; [onSend] checks again in the session itself and says whether the text went out.
 */
@Composable
internal fun QuickTextPicker(boardId: String?, locked: Boolean, onSend: (QuickText) -> Boolean, onEdit: () -> Unit, onClose: () -> Unit) {
    val vm: SettingsViewModel = viewModel()
    val all by vm.quickTexts.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    val list = QuickTexts.forBoard(all, boardId)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(QuickTextWords.BUTTON) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    locked -> Text(QuickTextWords.REFUSED, Modifier.testTag(QUICK_REFUSED_TAG).semantics { liveRegion = LiveRegionMode.Polite })
                    list.isEmpty() -> Text(QuickTextWords.NONE)
                    else -> list.forEach { q ->
                        OutlinedButton(
                            onClick = { if (onSend(q)) onClose() else failed = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(QUICK_ITEM_TAG),
                        ) { TextAndName(q, Modifier.weight(1f)) }
                    }
                }
                if (failed && !locked) Text(QuickTextWords.NOT_SENT, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(QuickTextWords.CLOSE) } },
        dismissButton = {
            TextButton(onClick = onEdit, enabled = !locked, modifier = Modifier.heightIn(min = 48.dp).testTag(QUICK_EDIT_TAG)) {
                Text(QuickTextWords.EDIT)
            }
        },
    )
}

/** The name, and always the text that would be sent, so a name cannot hide it. */
@Composable
private fun TextAndName(q: QuickText, modifier: Modifier) {
    Column(modifier) {
        if (q.label.isNotBlank()) Text(q.label, style = MaterialTheme.typography.titleSmall)
        Text(
            q.text + if (q.enter) " \u21B5" else "",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** All quick texts, to add, change and delete. [sessionBoard]: the board of the running session, which can have its own. */
@Composable
internal fun QuickTextEditor(boards: List<SavedBbs>, sessionBoard: String?, locked: Boolean, onClose: () -> Unit) {
    val vm: SettingsViewModel = viewModel()
    val all by vm.quickTexts.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<QuickText?>(null) }
    fun scopeName(id: String?) = if (id == null) QuickTextWords.EVERY_BOARD else boards.firstOrNull { it.id == id }?.displayName ?: QuickTextWords.THIS_BOARD
    val shown = if (sessionBoard == null) all else QuickTexts.forBoard(all, sessionBoard)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(QuickTextWords.EDIT) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(QuickTextWords.EXPLAIN)
                Text(QuickTextWords.WARNING, color = MaterialTheme.colorScheme.error)
                if (locked) {
                    Text(QuickTextWords.REFUSED, Modifier.testTag(QUICK_REFUSED_TAG).semantics { liveRegion = LiveRegionMode.Polite })
                } else {
                    if (shown.isEmpty()) Text(QuickTextWords.NONE)
                    shown.groupBy { it.boardId }.forEach { (id, texts) ->
                        Text(scopeName(id), style = MaterialTheme.typography.titleSmall)
                        texts.forEach { q ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextAndName(q, Modifier.weight(1f))
                                TextButton(
                                    onClick = { editing = q },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Edit ${q.title}" },
                                ) { Text("Edit") }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { editing = QuickText("", "", "", true, sessionBoard) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(QUICK_ADD_TAG),
                    ) { Text(QuickTextWords.ADD) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(QuickTextWords.CLOSE) } },
    )
    // A password question that comes up closes the form, and what was typed there with it.
    if (locked) editing = null
    editing?.let { q ->
        QuickTextForm(
            q, all, board = q.boardId ?: sessionBoard, boardName = scopeName(q.boardId ?: sessionBoard),
            onSave = { vm.saveQuickText(q.id.ifEmpty { null }, it); editing = null },
            onDelete = { vm.deleteQuickText(q.id); editing = null },
            onCancel = { editing = null },
        )
    }
}

@Composable
private fun QuickTextForm(
    q: QuickText,
    all: List<QuickText>,
    board: String?,
    boardName: String,
    onSave: (QuickText) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    // Plain remember, so a text typed here by mistake is not in the saved-instance Bundle.
    var label by remember { mutableStateOf(q.label) }
    var text by remember { mutableStateOf(q.text) }
    var enter by remember { mutableStateOf(q.enter) }
    var forBoard by remember { mutableStateOf(q.boardId != null) }
    val scope = if (forBoard) board else null
    val full = (q.id.isEmpty() || scope != q.boardId) && !QuickTexts.room(all, scope)
    val made = QuickTexts.make(q.id, label, text, enter, scope)
    val plain = KeyboardOptions(autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(QuickTextWords.EDIT_TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(QuickTextWords.WARNING, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = QuickTexts.clean(it, QuickTexts.MAX_TEXT) },
                    label = { Text(QuickTextWords.TEXT) },
                    singleLine = true,
                    keyboardOptions = plain,
                    modifier = Modifier.fillMaxWidth().testTag(QUICK_FIELD_TAG).semantics { contentDataType = ContentDataType.None },
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = QuickTexts.clean(it, QuickTexts.MAX_LABEL) },
                    label = { Text(QuickTextWords.LABEL) },
                    singleLine = true,
                    keyboardOptions = plain,
                    modifier = Modifier.fillMaxWidth().semantics { contentDataType = ContentDataType.None },
                )
                Tick(QuickTextWords.ENTER, enter) { enter = it }
                if (board != null) Tick("Only for $boardName", forBoard) { forBoard = it }
                if (full) Text(QuickTextWords.FULL, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { made?.let(onSave) },
                enabled = made != null && !full,
                modifier = Modifier.heightIn(min = 48.dp).testTag(QUICK_SAVE_TAG),
            ) { Text(QuickTextWords.SAVE) }
        },
        dismissButton = {
            if (q.id.isNotEmpty()) {
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(QuickTextWords.DELETE) }
            }
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(QuickTextWords.CANCEL) }
        },
    )
}

@Composable
private fun Tick(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
