package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.session.RipFilesNotice
import com.barelybooting.rip.session.RipFilesViewModel

const val RIP_FILES_BUTTON_TAG = "about-rip-files"
const val RIP_FILES_IN_USE_TAG = "about-rip-files-in-use"
const val RIP_FILES_ADD_TAG = "rip-files-add"
const val RIP_FILES_CLEAR_TAG = "rip-files-clear"
const val RIP_FILES_CLEAR_CONFIRM_TAG = "rip-files-clear-confirm"
const val RIP_FILE_REMOVE_TAG = "rip-file-remove"

/** #6: About's part: says when the user's own files are in use, and opens the screen that lists them. */
@Composable
fun RipFilesAbout(onOpen: () -> Unit) {
    val vm: RipFilesViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    RipFilesText.inUse(state.fonts.size, state.icons.size)?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(RIP_FILES_IN_USE_TAG))
    }
    OutlinedButton(
        onClick = { vm.forgetNotice(); onOpen() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RIP_FILES_BUTTON_TAG),
    ) { Text(RipFilesText.TITLE) }
}

/** #6: adds fonts and icons through the system file picker, lists them and removes them. */
@Composable
fun RipFilesScreen(onBack: () -> Unit) {
    BackHandler(enabled = true) { onBack() }
    val vm: RipFilesViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var askClear by remember { mutableStateOf(false) }
    // These files have no agreed MIME type, so the picker shows every file; the parser decides.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.import(uris.map { uri -> { readRipFile(context, uri) } })
    }

    LazyColumn(
        Modifier.safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Text(RipFilesText.TITLE, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { Text(RipFilesText.EXPLAIN) }
        item { Text(RipFilesText.KINDS, style = MaterialTheme.typography.bodySmall) }
        item {
            OutlinedButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = state.loaded && !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RIP_FILES_ADD_TAG),
            ) { Text(RipFilesText.ADD) }
        }
        item {
            val message = when (val n = notice) {
                null -> null
                is RipFilesNotice.Picked -> RipFilesText.outcome(n.outcomes)
                RipFilesNotice.Removed -> RipFilesText.REMOVED
                RipFilesNotice.StoreFailed -> RipFilesText.STORE_FAILED
            }
            message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
        if (!state.loaded) item { Text(RipFilesText.LOADING) }
        else if (state.fonts.isEmpty() && state.icons.isEmpty()) item { Text(RipFilesText.EMPTY) }
        names(RipFilesText.FONTS, state.fonts, !busy, vm::remove)
        names(RipFilesText.ICONS, state.icons, !busy, vm::remove)
        if (state.fonts.isNotEmpty() || state.icons.isNotEmpty()) item {
            OutlinedButton(
                onClick = { askClear = true },
                enabled = !busy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(RIP_FILES_CLEAR_TAG),
            ) { Text(RipFilesText.REMOVE_ALL) }
        }
        item {
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(RipFilesText.BACK) }
        }
    }

    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text(RipFilesText.REMOVE_ALL_TITLE) },
            text = { Text(RipFilesText.REMOVE_ALL_BODY) },
            confirmButton = {
                TextButton(
                    onClick = { askClear = false; vm.removeAll() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag(RIP_FILES_CLEAR_CONFIRM_TAG),
                ) { Text(RipFilesText.REMOVE_ALL) }
            },
            dismissButton = {
                TextButton(onClick = { askClear = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(RipFilesText.CANCEL) }
            },
        )
    }
}

private fun LazyListScope.names(title: String, names: List<String>, enabled: Boolean, onRemove: (String) -> Unit) {
    if (names.isEmpty()) return
    item { Text("$title (${names.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) }
    items(names, key = { it }) { name ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onRemove(name) },
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag(RIP_FILE_REMOVE_TAG).semantics { contentDescription = "${RipFilesText.REMOVE} $name" },
            ) { Text(RipFilesText.REMOVE) }
        }
    }
}
