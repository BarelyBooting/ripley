package com.barelybooting.rip.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.session.SettingsViewModel
import kotlinx.coroutines.delay

const val ROTATE_HINT_TAG = "rotate-hint"
const val ROTATE_HINT = "Turn your phone sideways for a bigger picture."
private const val SETTLE_MS = 1500L
private const val SHOWN_MS = 8000L

/** One line above the session bar, the first time a RIP picture stays up on an upright phone. Once per install. */
@Composable
internal fun RotateHint(picture: Boolean) {
    val vm: SettingsViewModel = viewModel()
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(picture) {
        showing = false
        if (!picture) return@LaunchedEffect
        delay(SETTLE_MS) // by now the stored settings have been read
        if (vm.settings.value.rotateHintShown) return@LaunchedEffect
        vm.change { it.copy(rotateHintShown = true) }
        showing = true
        delay(SHOWN_MS)
        showing = false
    }
    if (showing) {
        Text(
            ROTATE_HINT,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(8.dp).testTag(ROTATE_HINT_TAG),
        )
    }
}
