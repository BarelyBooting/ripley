package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.barelybooting.rip.transport.KnownHostsStore
import com.barelybooting.rip.transport.TrustedKey
import com.barelybooting.rip.transport.TrustedKeyList
import com.barelybooting.rip.transport.TrustedKeys
import com.barelybooting.rip.transport.sanitizeStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Words of the trusted-keys screen (#16), for the tests and the user guide. */
object TrustedKeysText {
    const val TITLE = "Trusted SSH host keys"
    const val EXPLAIN =
        "These are the server keys you chose to trust. Removing one means RIPley asks you to verify and trust the " +
            "server again the next time you connect."
    const val LOADING = "Reading trusted keys..."
    const val EMPTY = "No SSH host keys are trusted yet."
    const val UNREADABLE =
        "RIPley could not read the file of trusted keys, so it cannot list them. This does not mean there are none. " +
            "Nothing was changed. \"Clear connection data\" in About can remove all trusted keys."
    const val HASHED = "Host name hidden (hashed entry)"
    const val REMOVE = "Remove"
    const val CONFIRM_TITLE = "Remove this trusted key?"
    const val CONFIRM_BODY = "The next connection to this server will ask you to verify its key before you log in."
    const val CANCEL = "Cancel"
    const val REMOVED = "Key removed."
    const val NOT_FOUND = "That key was no longer in the file. Nothing was changed."
    const val FAILED = "Could not remove the key. Nothing was changed."
    const val BACK = "Back"

    /** "host, port 22" for each address the entry covers. */
    fun addresses(key: TrustedKey): String =
        if (key.hashed) HASHED
        else key.addresses.joinToString("\n") { "${sanitizeStatus(it.host, 255)}, port ${it.port}" }

    fun skipped(unreadable: Int, special: Int): String? = listOfNotNull(
        if (unreadable > 0) "Lines that could not be read and are not listed: $unreadable." else null,
        if (special > 0) "Special lines (such as revoked keys) that are not listed: $special." else null,
    ).joinToString(" ").ifEmpty { null }
}

const val TRUSTED_KEYS_BUTTON_TAG = "about-trusted-keys"
const val TRUSTED_KEY_REMOVE_TAG = "trusted-key-remove"
const val TRUSTED_KEY_CONFIRM_TAG = "trusted-key-confirm"

/** #16: lists the trusted host keys and removes one at a time. It never adds or replaces a key. */
@Composable
fun TrustedKeysScreen(onBack: () -> Unit) {
    BackHandler(enabled = true) { onBack() }
    val context = LocalContext.current
    val file = remember { File(context.filesDir, "known_hosts") }
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<TrustedKeyList?>(null) }
    var asking by remember { mutableStateOf<TrustedKey?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { TrustedKeys.read(file) } }

    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(TrustedKeysText.TITLE, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(TrustedKeysText.EXPLAIN, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        result?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        when (val l = list) {
            null -> Text(TrustedKeysText.LOADING)
            TrustedKeyList.Unreadable -> Text(TrustedKeysText.UNREADABLE, color = MaterialTheme.colorScheme.error)
            is TrustedKeyList.Loaded -> {
                TrustedKeysText.skipped(l.unreadableLines, l.specialLines)?.let { Text(it) }
                if (l.keys.isEmpty()) Text(TrustedKeysText.EMPTY)
                l.keys.forEach { key ->
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    KeyDetails(key)
                    OutlinedButton(
                        onClick = { result = null; asking = key },
                        modifier = Modifier.heightIn(min = 48.dp).testTag(TRUSTED_KEY_REMOVE_TAG).semantics {
                            contentDescription = "Remove key for ${TrustedKeysText.addresses(key)}"
                        },
                    ) { Text(TrustedKeysText.REMOVE) }
                }
            }
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)) {
            Text(TrustedKeysText.BACK)
        }
    }

    asking?.let { key ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(TrustedKeysText.CONFIRM_TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    KeyDetails(key)
                    Spacer(Modifier.height(8.dp))
                    Text(TrustedKeysText.CONFIRM_BODY)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = null
                        scope.launch {
                            val (message, fresh) = withContext(Dispatchers.IO) {
                                val message = try {
                                    if (KnownHostsStore.removeEntry(file, key)) TrustedKeysText.REMOVED
                                    else TrustedKeysText.NOT_FOUND
                                } catch (e: Exception) {
                                    TrustedKeysText.FAILED
                                }
                                message to TrustedKeys.read(file)
                            }
                            result = message
                            list = fresh
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TRUSTED_KEY_CONFIRM_TAG),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(TrustedKeysText.REMOVE) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(TrustedKeysText.CANCEL) } },
        )
    }
}

/** Host and port, key type and fingerprint. The type comes from the server, so it is made safe and bounded. */
@Composable
private fun KeyDetails(key: TrustedKey) {
    Text(TrustedKeysText.addresses(key), style = MaterialTheme.typography.titleMedium)
    Text(sanitizeStatus(key.type, 64), style = MaterialTheme.typography.bodySmall)
    SelectionContainer {
        Text(key.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
    }
}
