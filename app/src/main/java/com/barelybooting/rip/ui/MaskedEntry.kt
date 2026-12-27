package com.barelybooting.rip.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

const val MASKED_FIELD_TAG = "masked-field"

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * While this is in the composition the activity window carries FLAG_SECURE: no screenshots, no screen recording,
 * and a blank thumbnail in Recents. Nested uses are counted, so the flag is cleared only when the last one leaves.
 */
@Composable
fun SecureWindow() {
    val activity = LocalContext.current.activity() ?: return
    DisposableEffect(activity) {
        SecureCount.acquire(activity)
        onDispose { SecureCount.release(activity) }
    }
}

private object SecureCount {
    private var n = 0
    fun acquire(a: Activity) {
        if (n++ == 0) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    fun release(a: Activity) {
        if (--n <= 0) {
            n = 0
            a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

/**
 * Masked entry: a hidden field in its own secure window. What is typed is passed to [onSend] once and then
 * dropped: it is not kept in saved state, history, logs or the profile. The dialog window and the activity window
 * are both FLAG_SECURE while it is open.
 */
@Composable
fun MaskedEntryDialog(
    title: String,
    label: String,
    explanation: String,
    sendLabel: String = "Send",
    allowNoEnter: Boolean = true,
    onSend: (text: String, enter: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    // Plain remember, never rememberSaveable: the value must not go into the saved-instance Bundle.
    var value by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    SecureWindow()
    DisposableEffect(Unit) { onDispose { value = "" } }
    fun send(enter: Boolean) {
        val v = value
        value = ""
        onSend(v, enter)
    }
    Dialog(
        onDismissRequest = { value = ""; onCancel() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(explanation, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(label) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Send,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(onSend = { send(true) }),
                    // #11: password managers fill the connect form only. This value goes to a BBS or opens a key.
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(MASKED_FIELD_TAG)
                        .semantics { contentDataType = ContentDataType.None },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { value = ""; onCancel() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Cancel")
                    }
                    if (allowNoEnter) {
                        TextButton(onClick = { send(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Without Enter")
                        }
                    }
                    Button(onClick = { send(true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(sendLabel) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
