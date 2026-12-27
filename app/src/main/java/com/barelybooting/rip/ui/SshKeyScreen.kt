package com.barelybooting.rip.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.sshkey.PublicKeyInfo
import com.barelybooting.rip.sshkey.SshKeyViewModel

const val SSH_KEY_TOGGLE_TAG = "ssh-key-toggle"
const val SSH_KEY_MANAGE_TAG = "ssh-key-manage"
const val SSH_KEY_CREATE_TAG = "ssh-key-create"
const val SSH_KEY_IMPORT_TAG = "ssh-key-import"
const val SSH_KEY_SHARE_TAG = "ssh-key-share"
const val SSH_KEY_DELETE_TAG = "ssh-key-delete"
const val SSH_KEY_DELETE_CONFIRM_TAG = "ssh-key-delete-confirm"
const val SSH_KEY_FINGERPRINT_TAG = "ssh-key-fingerprint"
const val SSH_KEY_PUBLIC_TAG = "ssh-key-public"

/** #11: the connect form's key-login choice for this board, and the way to the key itself. */
@Composable
fun SshKeyLogin(checked: Boolean, onChange: (Boolean) -> Unit) {
    val vm: SshKeyViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    // Saved, so the dialog is still there when Android recreates the activity behind the file picker.
    var managing by rememberSaveable { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(SSH_KEY_TOGGLE_TAG)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Checkbox),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(SshKeyText.TOGGLE, modifier = Modifier.padding(start = 8.dp))
    }
    if (checked) {
        val missing = state.loaded && state.key == null
        Text(
            if (missing) SshKeyText.NO_KEY_YET else SshKeyText.TOGGLE_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedButton(
        onClick = { vm.forgetNotice(); managing = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SSH_KEY_MANAGE_TAG),
    ) { Text(SshKeyText.MANAGE) }

    if (managing) SshKeyDialog(vm, onClose = { managing = false })
}

/** Create, import, share and delete. A dialog over the form, so what was typed there is still there afterwards. */
@Composable
private fun SshKeyDialog(vm: SshKeyViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val asksPassphrase by vm.asksPassphrase.collectAsStateWithLifecycle()
    var askDelete by remember { mutableStateOf(false) }
    var shareFailed by remember { mutableStateOf(false) }
    // Key files have no agreed MIME type, so the picker shows every file; the parser decides.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFile { readKeyFile(context, uri) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(SshKeyText.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(SshKeyText.EXPLAIN)
                val key = state.key
                when {
                    !state.loaded -> Text(SshKeyText.LOADING)
                    key == null -> {
                        Text(SshKeyText.NONE)
                        KeyButton(SshKeyText.CREATE, SSH_KEY_CREATE_TAG, !busy) { vm.create() }
                        KeyButton(SshKeyText.IMPORT, SSH_KEY_IMPORT_TAG, !busy) { picker.launch(arrayOf("*/*")) }
                        Text(SshKeyText.IMPORT_NOTE, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        KeyDetails(key)
                        KeyButton(SshKeyText.SHARE, SSH_KEY_SHARE_TAG, !busy) { shareFailed = !sharePublicKey(context, key.line) }
                        KeyButton(SshKeyText.DELETE, SSH_KEY_DELETE_TAG, !busy, danger = true) { askDelete = true }
                    }
                }
                val message = if (shareFailed) SshKeyText.SHARE_FAILED else notice?.let(SshKeyText::notice)
                message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(SshKeyText.CLOSE) } },
    )

    if (asksPassphrase) {
        MaskedEntryDialog(
            title = SshKeyText.PASSPHRASE_TITLE,
            label = SshKeyText.PASSPHRASE_LABEL,
            explanation = SshKeyText.PASSPHRASE_EXPLAIN,
            sendLabel = SshKeyText.PASSPHRASE_OPEN,
            allowNoEnter = false,
            onSend = { text, _ -> vm.passphrase(text) },
            onCancel = vm::cancelPassphrase,
        )
    }
    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text(SshKeyText.DELETE_TITLE) },
            text = { Text(SshKeyText.DELETE_BODY) },
            confirmButton = {
                TextButton(
                    onClick = { askDelete = false; shareFailed = false; vm.delete() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SSH_KEY_DELETE_CONFIRM_TAG),
                ) { Text(SshKeyText.DELETE) }
            },
            dismissButton = {
                TextButton(onClick = { askDelete = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(SshKeyText.CANCEL) }
            },
        )
    }
}

/** Public data only. The line is not selectable: Share is the way out, and the clipboard stays for fingerprints (D-036). */
@Composable
private fun KeyDetails(key: PublicKeyInfo) {
    Text(SshKeyText.TYPE)
    Text(SshKeyText.FINGERPRINT, style = MaterialTheme.typography.labelMedium)
    Text(key.fingerprint, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag(SSH_KEY_FINGERPRINT_TAG))
    Text(SshKeyText.PUBLIC_KEY, style = MaterialTheme.typography.labelMedium)
    Text(
        key.line,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag(SSH_KEY_PUBLIC_TAG),
    )
    Text(SshKeyText.PUBLIC_NOTE, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun KeyButton(label: String, tag: String, enabled: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = if (danger) {
            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) { Text(label) }
}
