package com.barelybooting.rip.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.barelybooting.rip.protocol.BoardSeen
import com.barelybooting.rip.session.BoardMode
import com.barelybooting.rip.session.CheckReport
import com.barelybooting.rip.session.CheckState

const val CHECK_TAG = "check-board"
const val CHECK_RESULT_TAG = "check-board-result"
fun modeTag(mode: BoardMode): String = "check-mode-${mode.name}"

object BoardCheckText {
    const val CHECK = "Check this board"
    const val ABOUT = "Calls the board for a few seconds without logging in, to see which display modes it uses."
    const val CHECKING = "Checking. This takes up to half a minute."
    const val CANCEL = "Cancel check"
    const val SSH_ANSWERS = "An SSH server answers here. Display modes cannot be seen before login."
    const val SSH_PORT = "This is an SSH port, not Telnet."
    const val SWITCH = "Switch to SSH"
    const val NOTE = "A board can offer more after login, or when asked differently. Pick what you want to use."
    const val BY_HAND = "You can still add the board and choose the settings yourself."
}

/** The button by the address and, after a check, what was seen and the modes to pick from. */
@Composable
fun BoardCheckPanel(
    state: CheckState,
    selected: BoardMode,
    onCheck: () -> Unit,
    onCancel: () -> Unit,
    onPick: (BoardMode, BoardSeen) -> Unit,
    onSwitchToSsh: () -> Unit,
) {
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true) onCancel() }
    }
    val working = state == CheckState.Working
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = if (working) onCancel else onCheck,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(CHECK_TAG),
        ) { Text(if (working) BoardCheckText.CANCEL else BoardCheckText.CHECK) }
        val report = (state as? CheckState.Done)?.report
        val seen = (report as? CheckReport.Seen)?.seen
        Text(
            when (report) {
                null -> if (working) BoardCheckText.CHECKING else BoardCheckText.ABOUT
                is CheckReport.Seen -> BoardMode.summary(report.seen)
                CheckReport.SshPort -> BoardCheckText.SSH_PORT
                CheckReport.SshAnswers -> BoardCheckText.SSH_ANSWERS
                is CheckReport.Failed -> report.why + " " + BoardCheckText.BY_HAND
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(CHECK_RESULT_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (report == CheckReport.SshPort) {
            OutlinedButton(onClick = onSwitchToSsh, modifier = Modifier.heightIn(min = 48.dp)) { Text(BoardCheckText.SWITCH) }
        }
        if (seen != null) {
            BoardMode.entries.forEach { mode -> ModeRow(mode, mode.found(seen), selected == mode) { onPick(mode, seen) } }
            Text(BoardCheckText.NOTE, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ModeRow(mode: BoardMode, found: Boolean, selected: Boolean, onPick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(modeTag(mode))
            .selectable(selected = selected, onClick = onPick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(mode.label)
            Text(mode.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            if (found) "Found" else "Not seen",
            style = MaterialTheme.typography.labelMedium,
            color = if (found) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
