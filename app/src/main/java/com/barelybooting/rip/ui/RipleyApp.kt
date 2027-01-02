package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.data.Safety
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.HostKeyChange
import com.barelybooting.rip.session.SafetyViewModel
import com.barelybooting.rip.session.ProfilesViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.session.Screen
import com.barelybooting.rip.session.SessionViewModel

/** Top-level composition: connect or terminal, plus the host-key decision dialogs. */
@Composable
fun RipleyApp(vm: SessionViewModel) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val trust by vm.trust.collectAsStateWithLifecycle()
    val passwordAsked by vm.passwordAsked.collectAsStateWithLifecycle()
    val changed by vm.changedKey.collectAsStateWithLifecycle()
    val profilesVm: ProfilesViewModel = viewModel()
    viewModel<com.barelybooting.rip.session.RipFilesViewModel>() // #6: puts the user's own RIP fonts and icons to use
    val profiles by profilesVm.profiles.collectAsStateWithLifecycle()
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val homeList = rememberLazyListState() // here, not in HomeScreen: kept while another screen is up
    var showBbsList by rememberSaveable { mutableStateOf(false) }
    val bbsList = rememberLazyListState()
    // An entry of the BBS list on its way through the editor, not saved yet.
    var draft by remember { mutableStateOf<SavedBbs?>(null) }
    // The saved entry of the current session, for its own quick texts.
    var boardId by rememberSaveable { mutableStateOf<String?>(null) }
    // #22: terms before the first connection, the local block list, and "Report this board".
    val safetyVm: SafetyViewModel = viewModel()
    val safety by safetyVm.state.collectAsStateWithLifecycle()
    val target by vm.target.collectAsStateWithLifecycle()
    var report by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var blockedHost by remember { mutableStateOf<String?>(null) }
    // The last check before any connection: terms accepted and the host not blocked. Says why when it refuses.
    fun mayConnect(host: String): Boolean {
        val s = safety ?: return false
        return when (Safety.decide(s.termsAccepted, s.blocked, host)) {
            Safety.Decision.CONNECT -> true
            Safety.Decision.BLOCKED -> { blockedHost = host; false }
            Safety.Decision.NEEDS_TERMS -> false
        }
    }
    // Home is the saved-BBS list. editorFor: null = list, "" = add, otherwise the id of the entry being edited.
    var editorFor by rememberSaveable { mutableStateOf<String?>(null) }

    // Back behaviour. Current answer (rc7, 2026-12-13): on the terminal, Back is handled by TerminalScreen. While the
    // keyboard is up, the platform spends the first Back hiding it, so the session continues; the next Back offers
    // Disconnect in a dialog while a BBS session is live, and returns straight to the list once the session has
    // ended or failed. While a host-key dialog is up, Back is that dialog's dismissal (a refusal), handled by the
    // dialog itself. On the connect screen no handler is on, so Back leaves the app.
    // Superseded (D-011 item A text, 2026-11-30 to rc6): "one Back with the soft keyboard hidden ends the session";
    // it ran here as BackHandler(enabled = screen == Screen.TERMINAL) { vm.disconnect() }.

    val termsNeeded = safety?.let { Safety.termsNeeded(it.termsAccepted) }
    when {
        // Until the answer is read, nothing is shown, so the home screen never flashes up before the terms.
        screen == Screen.CONNECT && termsNeeded != false -> if (termsNeeded == true) TermsScreen(onAccept = { safetyVm.acceptTerms() })
        showAbout && screen == Screen.CONNECT -> AboutScreen(
            onBack = { showAbout = false },
            blocked = safety?.blocked.orEmpty(),
            onUnblock = { safetyVm.unblock(it) },
        )
        showSettings && screen == Screen.CONNECT -> SettingsScreen(profiles.orEmpty(), onBack = { showSettings = false })
        screen == Screen.CONNECT && editorFor != null -> {
            val id = editorFor
            val editing = profiles?.firstOrNull { it.id == id }
            BackHandler { editorFor = null }
            ConnectScreen(
                editing = editing ?: draft,
                isNew = editing == null,
                newId = profilesVm::newId,
                mayCheck = ::mayConnect,
                onConnect = { entry, isNew, pw ->
                    if (mayConnect(entry.host)) {
                        val saved = profilesVm.saveConnected(entry, isNew)
                        editorFor = null
                        showBbsList = false
                        boardId = saved.id
                        vm.connect(saved.toProfile(), pw)
                    }
                },
                onSave = { entry -> profilesVm.save(entry); editorFor = null },
                onCancel = { editorFor = null },
            )
        }
        showBbsList && screen == Screen.CONNECT -> BbsListScreen(
            saved = profiles.orEmpty(),
            newId = profilesVm::newId,
            onAdd = { profilesVm.add(it) },
            onToggleFavourite = { profilesVm.toggleFavourite(it) },
            onEdit = { draft = it; editorFor = "" },
            onBack = { showBbsList = false },
            listState = bbsList,
        )
        screen == Screen.CONNECT -> HomeScreen(
            profiles = profiles,
            onConnect = { b ->
                if (mayConnect(b.host)) {
                    boardId = b.id
                    vm.connect(profilesVm.saveConnected(b, isNew = false).toProfile(), "")
                }
            },
            onAdd = { draft = null; editorFor = "" },
            onEdit = { editorFor = it.id },
            onDelete = { profilesVm.delete(it.id) },
            onToggleFavourite = { profilesVm.toggleFavourite(it.id) },
            onDemo = vm::demo,
            onAbout = { showAbout = true },
            onSettings = { showSettings = true },
            onReport = { report = it.host to it.port },
            canConnect = { mayConnect(it.host) },
            listState = homeList,
            onList = { showBbsList = true },
        )
        screen == Screen.TERMINAL -> TerminalScreen(
            vm,
            onReport = target?.let { t -> { report = t } },
            board = profiles?.firstOrNull { it.id == boardId },
        )
    }

    // #9: file transfers, and the system picker they use.
    TransferDialogs(vm)
    SessionFileEnded(vm)

    report?.let { (host, port) ->
        ReportDialog(
            host = host,
            port = port,
            blocked = Safety.isBlocked(safety?.blocked.orEmpty(), host),
            onBlock = {
                safetyVm.block(host)
                report = null
                // Blocking from the session screen also ends that session.
                if (screen == Screen.TERMINAL && target?.first == host) vm.disconnect()
            },
            onClose = { report = null },
        )
    }
    blockedHost?.let { BlockedDialog(it, onClose = { blockedHost = null }) }

    trust?.let { req ->
        // 0.9.0: host, key type and a monospace fingerprint with a Copy button, instead of JSch's raw question.
        AlertDialog(
            onDismissRequest = { vm.answerTrust(req, false) },
            title = { Text(HostKeyText.UNKNOWN_TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val p = req.prompt
                    if (p == null) {
                        Text(req.message)
                    } else {
                        Text("RIPley has not seen this server's key before.")
                        LabeledValue("Host", p.host)
                        LabeledValue("Key type", p.keyType)
                        Text("SHA-256 fingerprint", style = MaterialTheme.typography.labelMedium)
                        Fingerprint(p.fingerprint, FINGERPRINT_TAG)
                        CopyFingerprint(p.fingerprint)
                    }
                    Text(
                        "Check the fingerprint with the BBS operator through a channel you trust, such as their " +
                            "website, before you continue. No password is sent until you choose.",
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.answerTrust(req, true) }) { Text(HostKeyText.TRUST) }
            },
            dismissButton = {
                TextButton(onClick = { vm.answerTrust(req, false) }) { Text(HostKeyText.REJECT) }
            },
        )
    }

    changed?.let { req -> ChangedKeyFlow(vm, req) }

    passwordAsked?.let { req ->
        key(req) {
            MaskedEntryDialog(
                title = SshPasswordText.TITLE,
                label = SshPasswordText.LABEL,
                explanation = SshPasswordText.explain(req),
                sendLabel = "Connect",
                allowNoEnter = false,
                onSend = { pw, _ -> vm.answerPassword(req, pw) },
                onCancel = { vm.answerPassword(req, null) },
            )
        }
    }
}

@Composable
private fun ChangedKeyFlow(vm: SessionViewModel, req: HostKeyChange) {
    val stage by req.stage.collectAsStateWithLifecycle()
    when (stage) {
        HostKeyChange.Stage.REFUSE_OR_REPLACE -> ChangedKeyDialog(vm, req)
        HostKeyChange.Stage.CONFIRM_REPLACE -> ReplaceConfirmDialog(vm, req)
    }
}

/** Default answer is refuse. Replacing the saved key is a separate, labelled action in the dismiss slot. */
@Composable
private fun ChangedKeyDialog(vm: SessionViewModel, req: HostKeyChange) {
    AlertDialog(
        onDismissRequest = { vm.answerChangedKey(req, false) },
        title = { Text("Host key changed") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "The server's SSH host key no longer matches the key you trusted for ${req.host}. " +
                        "The operator may have reinstalled the server, or someone may be intercepting the " +
                        "connection. Nothing was sent, and the connection is on hold.",
                )
                Text("Trusted key", style = MaterialTheme.typography.labelMedium)
                Fingerprint(req.savedFingerprint, SAVED_FINGERPRINT_TAG)
                Text("Key the server sent now", style = MaterialTheme.typography.labelMedium)
                Fingerprint(req.newFingerprint, FINGERPRINT_TAG)
                CopyFingerprint(req.newFingerprint)
                Text("Keep refusing unless the operator has confirmed the new key.")
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.answerChangedKey(req, false) }) { Text("Refuse (keep saved key)") }
        },
        dismissButton = {
            TextButton(
                onClick = { vm.offerReplaceChangedKey(req) },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Replace trusted key…") }
        },
    )
}

/** Second confirmation before a saved key is replaced. Cancel is the default and refuses. */
@Composable
private fun ReplaceConfirmDialog(vm: SessionViewModel, req: HostKeyChange) {
    AlertDialog(
        onDismissRequest = { vm.answerChangedKey(req, false) },
        title = { Text("Replace the saved key for ${req.host}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The trusted key will be removed and the new key stored, then the connection continues.")
                Text("Removed", style = MaterialTheme.typography.labelMedium)
                Fingerprint(req.savedFingerprint, SAVED_FINGERPRINT_TAG)
                Text("Stored", style = MaterialTheme.typography.labelMedium)
                Fingerprint(req.newFingerprint, FINGERPRINT_TAG)
                Text("Do this only if the operator has confirmed the new key.")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { vm.answerChangedKey(req, true) },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Replace and connect") }
        },
        dismissButton = {
            TextButton(onClick = { vm.answerChangedKey(req, false) }) { Text("Cancel (keep saved key)") }
        },
    )
}

/** Words of the host-key dialogs that tests and the user guide refer to. */
object HostKeyText {
    const val UNKNOWN_TITLE = "Verify SSH server identity"
    const val TRUST = "Trust and continue"
    const val REJECT = "Reject"
    const val COPY = "Copy fingerprint"
    const val COPIED = "Fingerprint copied"
}

const val FINGERPRINT_TAG = "host-key-fingerprint"
const val SAVED_FINGERPRINT_TAG = "host-key-saved-fingerprint"
const val COPY_FINGERPRINT_TAG = "host-key-copy"

@Composable
private fun LabeledValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A fingerprint in monospace, selectable, wrapping anywhere it has to (it has no spaces), never cut short. */
@Composable
private fun Fingerprint(value: String, tag: String) {
    SelectionContainer {
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(tag),
        )
    }
}

/** Copies exactly [fingerprint] (and nothing else) to the clipboard, then says so. Not shown for anything else (D-036). */
@Composable
private fun CopyFingerprint(fingerprint: String) {
    if (!FingerprintClipboard.isFingerprint(fingerprint)) return
    val context = LocalContext.current
    var copied by remember(fingerprint) { mutableStateOf(false) }
    OutlinedButton(
        onClick = {
            copied = FingerprintClipboard.copy(context, fingerprint)
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag(COPY_FINGERPRINT_TAG),
    ) { Text(if (copied) HostKeyText.COPIED else HostKeyText.COPY) }
}
