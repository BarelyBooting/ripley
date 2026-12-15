package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * About box with the licence texts that ship inside the APK under assets/licences/.
 * The text itself comes from [AboutText], which the JVM tests check.
 */
@Composable
fun AboutScreen(onBack: () -> Unit, blocked: Set<String> = emptySet(), onUnblock: (String) -> Unit = {}) {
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
    val storage = remember(saved) {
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

const val ABOUT_TERMS_TAG = "about-terms"
const val BLOCKED_HEADING = "Blocked boards"
