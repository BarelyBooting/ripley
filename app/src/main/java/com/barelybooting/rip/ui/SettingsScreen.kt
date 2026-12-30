package com.barelybooting.rip.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.data.AppTheme
import com.barelybooting.rip.data.ModemSpeed
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.TerminalFont
import com.barelybooting.rip.session.SettingsViewModel

const val SETTINGS_TAG = "settings-screen"
const val SETTINGS_SOUND_TAG = "settings-sound"
const val SETTINGS_DIAL_TAG = "settings-dial"
const val SETTINGS_QUICK_TAG = "settings-quick-texts"

/** Tag of one theme or font choice. */
fun settingsChoiceTag(choice: Enum<*>) = "settings-${choice.name}"

/** Choices for the whole app, and the way to the quick texts and the board-list backup. */
@Composable
fun SettingsScreen(boards: List<SavedBbs>, onBack: () -> Unit) {
    val vm: SettingsViewModel = viewModel()
    val s by vm.settings.collectAsStateWithLifecycle()
    var quick by rememberSaveable { mutableStateOf(false) }
    BackHandler { onBack() }
    Box(Modifier.fillMaxSize().safeDrawingPadding().testTag(SETTINGS_TAG), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("\u2039 Back") }
                Text(SettingsText.TITLE, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            Toggle(SettingsText.SOUND, SettingsText.SOUND_NOTE, s.sound, SETTINGS_SOUND_TAG) { on -> vm.change { it.copy(sound = on) } }
            Toggle(SettingsText.DIAL, SettingsText.DIAL_NOTE, s.dialSound, SETTINGS_DIAL_TAG) { on -> vm.change { it.copy(dialSound = on) } }
            Heading(SettingsText.SPEED)
            Column(Modifier.selectableGroup()) {
                ModemSpeed.entries.forEach { m -> Choice(m.label, m, s.speed == m) { vm.change { it.copy(speed = m) } } }
            }
            Note(SettingsText.SPEED_NOTE)
            Heading(SettingsText.THEME)
            Column(Modifier.selectableGroup()) {
                AppTheme.entries.forEach { t -> Choice(t.label, t, s.theme == t) { vm.change { it.copy(theme = t) } } }
            }
            Note(SettingsText.THEME_NOTE)
            Heading(SettingsText.FONT)
            Column(Modifier.selectableGroup()) {
                TerminalFont.entries.forEach { f -> Choice(f.label, f, s.font == f) { vm.change { it.copy(font = f) } } }
            }
            Note(SettingsText.FONT_NOTE)
            Heading(QuickTextWords.BUTTON)
            Note(QuickTextWords.EXPLAIN)
            OutlinedButton(
                onClick = { quick = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SETTINGS_QUICK_TAG),
            ) { Text(QuickTextWords.EDIT) }
            BackupSection()
        }
    }
    if (quick) QuickTextEditor(boards, sessionBoard = null, locked = false, onClose = { quick = false })
}

@Composable
internal fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp).semantics { heading() })

@Composable
internal fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Toggle(title: String, note: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).toggleable(value = on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Note(note)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun Choice(label: String, value: Enum<*>, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(settingsChoiceTag(value))
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
