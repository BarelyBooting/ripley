package com.barelybooting.rip.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.autofill.contentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.protocol.BoardSeen
import com.barelybooting.rip.session.BoardCheckViewModel
import com.barelybooting.rip.session.BoardMode
import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.CheckReport
import com.barelybooting.rip.session.CheckState
import com.barelybooting.rip.session.ConnectForm
import com.barelybooting.rip.session.FormField
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.TermSize

const val EDITOR_TAG = "profile-editor"
const val ADVANCED_TAG = "profile-advanced"

/** Test tag of one screen size or text encoding choice. */
fun choiceTag(choice: Enum<*>): String = "choice-${choice.name}"

/** Shown under the protocol choice while Telnet is selected. The dialog before a board's first call says it too. */
const val TELNET_NOTE = "Telnet is what most boards use. It is not encrypted, so pick a password you use nowhere else."

/**
 * Add or edit one saved BBS (the rc3 connect form, now the profile editor). Field labels are unchanged from rc3, so
 * the device tests and users find the same words. The password is held in remember, never in saved state, and is
 * never part of the saved profile.
 *
 * [onConnect] receives the entry to save and connect, and the password; [onSave] saves without connecting.
 * [mayCheck] is the last word before "Check this board" calls a host, as before any other call.
 */
@Composable
fun ConnectScreen(
    editing: SavedBbs?,
    newId: () -> String,
    mayCheck: (host: String) -> Boolean,
    onConnect: (entry: SavedBbs, isNew: Boolean, password: String) -> Unit,
    onSave: (SavedBbs) -> Unit,
    onCancel: () -> Unit,
    /** True for [editing] too when it is a filled-in form that is not saved yet. */
    isNew: Boolean = editing == null,
) {
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var ssh by rememberSaveable { mutableStateOf(editing?.ssh ?: false) }
    var host by rememberSaveable { mutableStateOf(editing?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(editing?.port?.toString() ?: "23") }
    var user by rememberSaveable { mutableStateOf(editing?.sshUser.orEmpty()) }
    var handle by rememberSaveable { mutableStateOf(editing?.bbsHandle.orEmpty()) }
    var favourite by rememberSaveable { mutableStateOf(editing?.favourite ?: false) }
    var graphics by rememberSaveable { mutableStateOf(editing?.graphics ?: GraphicsMode.RIP_154) }
    var size by rememberSaveable { mutableStateOf(editing?.size ?: TermSize.S80X25) }
    var charset by rememberSaveable { mutableStateOf(editing?.charset ?: Charset.CP437) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var appIdentity by rememberSaveable { mutableStateOf(editing?.appIdentity ?: false) }
    val id = rememberSaveable { editing?.id ?: newId() }
    var password by remember { mutableStateOf("") }
    var hostError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }
    var userError by remember { mutableStateOf<String?>(null) }
    var pendingTelnet by remember { mutableStateOf<SavedBbs?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }
    val hostFocus = remember { FocusRequester() }
    val portFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val checker: BoardCheckViewModel = viewModel()
    val check by checker.state.collectAsStateWithLifecycle()

    // A typed password makes this a secure window (no screenshots or recording) until it is sent or cleared.
    if (password.isNotEmpty()) SecureWindow()

    // A pasted "telnet://host:port" goes into its fields. A result for another address is no use, so it goes.
    fun splitAddress() {
        val a = ConnectForm.parseAddress(host) ?: return
        if (a.host == host.trim() && a.port == null && a.ssh == null) return
        checker.cancel()
        host = a.host
        if (a.ssh != null && a.ssh != ssh) {
            ssh = a.ssh
            port = ConnectForm.portAfterProtocolSwitch(port, a.ssh)
        }
        a.port?.let { port = it; portError = null }
        hostError = null
        formError = null
    }

    fun pick(mode: BoardMode, seen: BoardSeen) {
        graphics = mode.graphics
        charset = mode.charset(seen, charset)
    }

    fun checkBoard() {
        splitAddress()
        val r = ConnectForm.validate(host, port, "", false, graphics) // the SSH username is not needed for this
        hostError = r.hostError
        portError = r.portError
        val p = r.profile
        when {
            r.firstInvalid == FormField.HOST -> runCatching { hostFocus.requestFocus() }
            p == null -> runCatching { portFocus.requestFocus() }
            mayCheck(p.host) -> {
                focus.clearFocus() // the keyboard would cover the result
                checker.start(p.host, p.port.toInt(), ssh)
            }
        }
    }

    LaunchedEffect(check) {
        val seen = ((check as? CheckState.Done)?.report as? CheckReport.Seen)?.seen
        if (seen != null && checker.takeFresh()) pick(BoardMode.best(seen), seen)
    }

    // The first bad field takes focus (and scrolls into view) and a summary appears beside the button.
    fun validated(saving: Boolean = false): SavedBbs? {
        splitAddress()
        val r = ConnectForm.validate(host, port, user, ssh, graphics, size, charset)
        hostError = r.hostError
        portError = r.portError
        userError = r.userError
        formError = if (r.profile == null) ConnectForm.summaryError(saving) else null
        when (r.firstInvalid) {
            FormField.HOST -> runCatching { hostFocus.requestFocus() }
            FormField.PORT -> runCatching { portFocus.requestFocus() }
            FormField.USER -> runCatching { userFocus.requestFocus() }
            null -> Unit
        }
        val p = r.profile ?: return null
        val entry = SavedBbs(
            id = id, name = name.trim(), host = p.host, port = p.port.toInt(), ssh = p.ssh, graphics = p.graphics,
            sshUser = if (p.ssh) p.user else "", bbsHandle = handle.trim(), favourite = favourite,
            lastConnectedMs = editing?.lastConnectedMs ?: 0L, appIdentity = p.ssh && appIdentity,
            size = p.size, charset = p.charset,
        )
        // Another host, port or protocol is another board: never called yet, so Telnet asks again.
        return if (editing == null || editing.sameLine(entry)) entry else entry.copy(lastConnectedMs = 0L)
    }

    fun submit() {
        val entry = validated() ?: return
        if (!entry.asksAboutTelnet) {
            val pw = password
            password = ""
            onConnect(entry, isNew, if (entry.ssh) pw else "")
        } else {
            pendingTelnet = entry
        }
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .testTag(EDITOR_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹ Back") }
                Text(
                    if (isNew) "Add BBS" else "Edit BBS",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text("Name (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                // Straight to the address: the next thing in focus order is the protocol choice, which takes no typing.
                keyboardActions = KeyboardActions(onNext = { hostFocus.requestFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Connection protocol", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf("Telnet (unencrypted)" to false, "SSH (encrypted)" to true).forEachIndexed { index, (label, isSsh) ->
                    SegmentedButton(
                        selected = ssh == isSsh,
                        onClick = {
                            if (ssh != isSsh) {
                                checker.cancel()
                                ssh = isSsh
                                // Follow the protocol's default port unless the user chose another one.
                                port = ConnectForm.portAfterProtocolSwitch(port, isSsh)
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                        label = { Text(label) },
                    )
                }
            }

            if (!ssh) {
                Text(
                    TELNET_NOTE,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = host,
                onValueChange = {
                    if (it != host) checker.cancel()
                    val pasted = it.length > host.length + 1
                    host = it
                    hostError = null
                    formError = null
                    if (pasted) splitAddress() // typed by hand, it waits until the field is left
                },
                label = { Text("BBS host or IP") },
                singleLine = true,
                isError = hostError != null,
                supportingText = hostError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().focusRequester(hostFocus).onFocusChanged { if (!it.isFocused) splitAddress() },
            )
            OutlinedTextField(
                value = port,
                onValueChange = {
                    val digits = it.filter(Char::isDigit).take(5)
                    if (digits != port) checker.cancel()
                    port = digits
                    portError = null
                    formError = null
                },
                label = { Text("Port") },
                singleLine = true,
                isError = portError != null,
                supportingText = portError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (ssh) ImeAction.Next else ImeAction.Go),
                // Past the check button, straight to the next field.
                keyboardActions = KeyboardActions(onNext = { runCatching { userFocus.requestFocus() } }, onGo = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(portFocus),
            )
            BoardCheckPanel(
                state = check,
                selected = BoardMode.of(graphics, charset),
                onCheck = ::checkBoard,
                onCancel = checker::cancel,
                onPick = ::pick,
                onSwitchToSsh = {
                    checker.cancel()
                    ssh = true // the port stays: it is the one that answered
                },
            )

            if (ssh) {
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it; userError = null; formError = null },
                    label = { Text("SSH username") },
                    singleLine = true,
                    isError = userError != null,
                    supportingText = { Text(userError ?: "Opens the SSH connection. Your BBS may ask for its own login after that.") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    // #11: hints for the user's password manager. It can fill the two SSH fields; Connect stays manual.
                    modifier = Modifier.fillMaxWidth().focusRequester(userFocus).contentType(ContentType.Username),
                )
                SshKeyLogin(checked = appIdentity, onChange = { appIdentity = it })
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = favourite, onValueChange = { favourite = it }, role = Role.Checkbox),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = favourite, onCheckedChange = null)
                Text("Pin to Favorites", modifier = Modifier.padding(start = 8.dp))
            }

            // 0.9.0: less common settings in an Advanced section. The header always names the graphics mode, so a
            // saved non-default choice stays visible while the section is closed.
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(ADVANCED_TAG)
                    .toggleable(value = advanced, onValueChange = { advanced = it }, role = Role.Button)
                    .semantics { stateDescription = if (advanced) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Advanced", style = MaterialTheme.typography.titleSmall)
                    Text(
                        ConnectForm.advancedSummary(graphics, handle, size, charset),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(if (advanced) "▲" else "▼", modifier = Modifier.padding(horizontal = 8.dp))
            }
            if (advanced) {
                if (ssh) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("SSH password (not saved)") },
                        supportingText = { Text("Most boards need none. If the server wants one, RIPley asks when you connect.") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().contentType(ContentType.Password),
                    )
                }
                Text("Graphics compatibility", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
                GraphicsMode.choices.forEach { mode ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = graphics == mode, onClick = { graphics = mode }, role = Role.RadioButton),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = graphics == mode, onClick = null)
                        Text(mode.label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Text(
                    "RIP 2.0 support is incomplete. The extras are not part of any RIP standard; few boards use them. If a board's art looks wrong, try ANSI only.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                // The chosen size is kept while RIP is selected, so trying RIP and going back loses nothing.
                val shownSize = size.allowedWith(graphics)
                Text("Screen size", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
                TermSize.entries.forEach { s ->
                    ChoiceRow(
                        label = s.label,
                        selected = shownSize == s,
                        onSelect = { size = s },
                        enabled = s.allowedWith(graphics) == s,
                        modifier = Modifier.testTag(choiceTag(s)).semantics { contentDescription = ConnectForm.sizeDescription(s) },
                    )
                }
                Text(ConnectForm.SIZE_NOTE, style = MaterialTheme.typography.bodyMedium)
                Text("Text encoding", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
                Charset.entries.forEach { c ->
                    ChoiceRow(c.label, selected = charset == c, onSelect = { charset = c }, modifier = Modifier.testTag(choiceTag(c)))
                }
                Text(ConnectForm.CHARSET_NOTE, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = handle,
                    onValueChange = { handle = it.take(40) },
                    label = { Text("BBS handle (optional)") },
                    supportingText = { Text("A reminder of your BBS login name. RIPley never types it for you.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            formError?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(onClick = ::submit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Connect")
            }
            Text(
                "Connect also saves this BBS to your list. Passwords are never saved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { validated(saving = true)?.let(onSave) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Save")
            }
        }
    }

    pendingTelnet?.let { entry ->
        TelnetWarningDialog(
            onConnect = {
                pendingTelnet = null
                onConnect(entry, isNew, "")
            },
            onCancel = { pendingTelnet = null },
        )
    }
}

/** One radio choice across the whole width, in the style of the graphics choice. */
@Composable
private fun ChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            label,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** The cleartext warning, shown before a Telnet board's first call. */
@Composable
fun TelnetWarningDialog(onConnect: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Unencrypted connection") },
        text = { Text("Telnet sends your login and everything else without encryption. RIPley says this once for each board.") },
        confirmButton = { TextButton(onClick = onConnect) { Text("Connect") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
