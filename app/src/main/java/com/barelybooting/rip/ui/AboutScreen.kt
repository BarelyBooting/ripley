package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.barelybooting.rip.data.ConnectionData
import com.barelybooting.rip.data.ProfileStore
import com.barelybooting.rip.session.PartialFiles
import java.io.File

/**
 * About box with the licence texts that ship inside the APK under assets/licences/.
 * The text itself comes from [AboutText], which the JVM tests check.
 */
@Composable
fun AboutScreen(onBack: () -> Unit, blocked: Set<String> = emptySet(), onUnblock: (String) -> Unit = {}) {
    // #16: the trusted-keys screen replaces About until Back.
    var showKeys by rememberSaveable { mutableStateOf(false) }
    if (showKeys) {
        TrustedKeysScreen(onBack = { showKeys = false })
        return
    }
    // #6: so does the screen of the user's own RIP fonts and icons.
    var showRipFiles by rememberSaveable { mutableStateOf(false) }
    if (showRipFiles) {
        RipFilesScreen(onBack = { showRipFiles = false })
        return
    }
    BackHandler(enabled = true) { onBack() }
    var showTerms by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // versionName and versionCode as installed, so a tester can tell builds apart on the device.
    val version = remember {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        } catch (e: Exception) {
            "unknown"
        }
    }
    // rc6: storage check (counts, times and paths only), so a tester can see whether data survived an update.
    val saved by androidx.compose.runtime.produceState<Int?>(null) {
        value = try {
            com.barelybooting.rip.data.BbsProfileStore(context).profiles.first().size
        } catch (e: Exception) {
            -1
        }
    }
    // Bumped after "Clear connection data", so the storage check below is read again.
    var cleared by remember { mutableIntStateOf(0) }
    val storage = remember(saved, cleared) {
        val pm = context.packageManager
        val info = try { pm.getPackageInfo(context.packageName, 0) } catch (e: Exception) { null }
        val installer = try {
            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(context.packageName).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(context.packageName)
        } catch (e: Exception) { null }
        com.barelybooting.rip.data.StorageDiagnostics.lines(
            context.filesDir, saved, info?.firstInstallTime ?: 0L, info?.lastUpdateTime ?: 0L, installer,
            info?.longVersionCode ?: 0L,
            signer = try {
                val si = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo
                si?.apkContentsSigners?.firstOrNull()?.toByteArray()?.let { cert ->
                    java.security.MessageDigest.getInstance("SHA-256").digest(cert).take(4)
                        .joinToString("") { "%02x".format(it) }
                }
            } catch (e: Exception) { null },
            androidUser = android.os.Process.myUserHandle().hashCode(),
        )
    }
    // The asset list and texts are read once; a missing file shows an explicit error line.
    val licences = remember {
        val names = try {
            context.assets.list("licences")?.sorted().orEmpty()
        } catch (e: java.io.IOException) {
            emptyList()
        }
        names.map { name ->
            name to try {
                context.assets.open("licences/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: java.io.IOException) {
                "COULD NOT READ licences/$name: ${e.message}"
            }
        }
    }

    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(AboutText.TITLE, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text("Version $version", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        AboutText.paragraphs.forEach { paragraph ->
            Text(paragraph, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
        }

        RipFilesAbout(onOpen = { showRipFiles = true })
        Spacer(Modifier.height(12.dp))
        PrivacyPolicyLink()
        Spacer(Modifier.height(12.dp))

        // #22: the terms stay readable, and blocked boards are unblocked here.
        OutlinedButton(
            onClick = { showTerms = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(ABOUT_TERMS_TAG),
        ) { Text(TermsText.ABOUT_BUTTON) }
        Spacer(Modifier.height(12.dp))
        Text(BLOCKED_HEADING, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (blocked.isEmpty()) {
            Text("No boards are blocked.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(
                "RIPley will not connect to these hosts until you unblock them.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        blocked.sorted().forEach { host ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(host, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { onUnblock(host) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Unblock $host" },
                ) { Text("Unblock") }
            }
        }
        Spacer(Modifier.height(12.dp))

        Text("Storage check", style = MaterialTheme.typography.titleMedium)
        storage.forEach { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth()) }
        Spacer(Modifier.height(12.dp))

        OutlinedButton(
            onClick = { showKeys = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRUSTED_KEYS_BUTTON_TAG),
        ) { Text(TrustedKeysText.TITLE) }
        Spacer(Modifier.height(12.dp))

        ClearConnectionData(onCleared = { cleared++ })
        Spacer(Modifier.height(12.dp))

        Text("Licenses", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (licences.isEmpty()) {
            Text("No license files are packaged. This is a build error.", style = MaterialTheme.typography.bodyMedium)
        }
        licences.forEach { (name, body) ->
            Text(name, style = MaterialTheme.typography.labelLarge)
            Text(body, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
        }

        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Back")
        }
    }
    if (showTerms) TermsDialog(onClose = { showTerms = false })
}

/** Words of "Clear connection data" (#19), for the device tests and the user guide. */
object ClearDataText {
    const val HEADING = "Connection data"
    const val EXPLAIN =
        "RIPley remembers the last board you connected to (host, port, protocol and SSH username) and the SSH host " +
            "keys you chose to trust, and it holds unfinished downloads you kept, for up to " +
            "${PartialFiles.MAX_AGE_DAYS} days. Deleting a board also removes its last-connection record. Your saved BBS list " +
            "is not changed here."
    const val BUTTON = "Clear connection data"
    const val TITLE = "Clear connection data?"
    const val BODY =
        "This removes the record of your last connection: host, port, protocol and SSH username, " +
            "and any unfinished downloads you kept. Your saved BBS list is not changed."
    const val HOST_KEYS = "Also remove all trusted SSH host keys"
    const val HOST_KEYS_NOTE =
        "If you remove them, each SSH board shows its key fingerprint again the next time you connect, and you " +
            "need to verify it before you log in."
    const val CONFIRM = "Clear"
    const val CANCEL = "Cancel"
    const val DONE = "Connection data cleared. Trusted host keys were kept."
    const val DONE_WITH_KEYS = "Connection data and trusted host keys cleared."
    const val FAILED = "Could not clear connection data. Try again, or clear the app's storage in Android settings."
}

const val CLEAR_DATA_BUTTON_TAG = "clear-connection-data"
const val CLEAR_DATA_HOST_KEYS_TAG = "clear-connection-data-host-keys"

/**
 * #19: clears the last-connection record and, only when the box is ticked, every trusted SSH host key. About is shown
 * only on the home screen, so no session is using known_hosts while this runs.
 */
@Composable
private fun ClearConnectionData(onCleared: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    Text(ClearDataText.HEADING, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Text(ClearDataText.EXPLAIN, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
    OutlinedButton(
        onClick = { result = null; asking = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp).testTag(CLEAR_DATA_BUTTON_TAG),
    ) { Text(ClearDataText.BUTTON) }
    result?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        )
    }

    if (asking) {
        var hostKeys by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(ClearDataText.TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ClearDataText.BODY)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = hostKeys, role = Role.Checkbox, onValueChange = { hostKeys = it })
                            .testTag(CLEAR_DATA_HOST_KEYS_TAG),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = hostKeys, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(ClearDataText.HOST_KEYS)
                    }
                    Text(ClearDataText.HOST_KEYS_NOTE, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val alsoKeys = hostKeys
                        asking = false
                        scope.launch {
                            result = try {
                                ConnectionData.clear(
                                    ProfileStore(context), File(context.filesDir, "known_hosts"), alsoKeys,
                                    PartialFiles(File(context.filesDir, PartialFiles.DIR)),
                                )
                                if (alsoKeys) ClearDataText.DONE_WITH_KEYS else ClearDataText.DONE
                            } catch (e: Exception) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                ClearDataText.FAILED
                            }
                            onCleared()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(ClearDataText.CONFIRM) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(ClearDataText.CANCEL) } },
        )
    }
}

const val ABOUT_TERMS_TAG = "about-terms"
const val BLOCKED_HEADING = "Blocked boards"
