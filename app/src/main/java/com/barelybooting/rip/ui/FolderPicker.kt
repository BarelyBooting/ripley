package com.barelybooting.rip.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

/**
 * The system's folder picker, for saving a whole batch with one choice. In its own file so that this one picker, which
 * gives more than a single document, is allowed here only (ClosedSurfaceTest). Returns what opens it.
 */
@Composable
internal fun rememberFolderPicker(onFolder: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onFolder(uri)
    }
    return { launcher.launch(null) }
}
