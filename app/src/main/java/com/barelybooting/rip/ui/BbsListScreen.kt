package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.barelybooting.rip.data.BbsList
import com.barelybooting.rip.data.BbsListFilter
import com.barelybooting.rip.data.BbsListIndex
import com.barelybooting.rip.data.BbsListOrder
import com.barelybooting.rip.data.BbsSort
import com.barelybooting.rip.data.ListedBbs
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.SavedBbsList
import com.barelybooting.rip.session.BbsListFault
import com.barelybooting.rip.session.BbsListViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

const val BBS_LIST_BUTTON_TAG = "home-bbs-list"
const val BBS_LIST_TAG = "bbs-list"
const val BBS_LIST_SEARCH_TAG = "bbs-list-search"
const val BBS_LIST_ROW_TAG = "bbs-list-row"
const val BBS_LIST_ADD_TAG = "bbs-list-add"

/** Words of the BBS list screen. It names no list and no board: the file is the user's own. */
object BbsListText {
    const val TITLE = "BBS list"
    const val EMPTY = "Opens a BBS list file you have downloaded, so you can search it and add boards from it. " +
        "These file types work: .zip, .txt, .csv and SyncTERM .lst."
    const val OPEN = "Open list file"
    const val REPLACE = "Open another file"
    const val REMOVE = "Remove list"
    const val LOADING = "Loading…"
    const val READING = "Reading the file…"
    const val SEARCH = "Search"
    const val CLEAR = "Clear"
    const val NO_PICKER = "This phone has no app for choosing files."
    const val ADD = "Add"
    const val ADDED = "Added"
    const val ADD_AND_EDIT = "Add and edit"
    const val NEEDS_USER = "SSH needs a username. Use Add and edit to enter it."

    fun about(l: BbsList, date: String): String = listOfNotNull(
        "${l.file}, opened $date.",
        when (l.skipped) { 0 -> null; 1 -> "1 entry could not be used."; else -> "${l.skipped} entries could not be used." },
    ).joinToString(" ")

    fun count(found: Int, all: Int): String = if (found == all) boards(all) else "$found of ${boards(all)}"

    private fun boards(n: Int) = if (n == 1) "1 board" else "$n boards"

    /** Lists leave a part empty when there is no state: "Oslo, , Norway". */
    fun place(b: ListedBbs): String = b.location.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

    /** Starts with what the list is sorted by, when that is not in the line anyway. */
    fun line(b: ListedBbs, by: BbsSort = BbsSort.NAME): String = listOf(
        when (by) {
            BbsSort.NODES -> when (b.nodes) { "" -> ""; "1" -> "1 node"; else -> "${b.nodes} nodes" }
            BbsSort.UPDATED -> b.updated
            else -> ""
        },
        place(b), b.software,
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    fun fault(f: BbsListFault): String = when (f) {
        BbsListFault.CANNOT_READ -> "The file could not be read."
        BbsListFault.TOO_LARGE -> "The file is too large for a BBS list."
        BbsListFault.NOT_A_LIST -> "RIPley found no boards in this file."
        BbsListFault.NOT_STORED -> "The list could not be saved. The storage may be full."
    }
}

/** Search the list file the user opened, and add boards from it. Nothing here connects. */
@Composable
fun BbsListScreen(
    saved: List<SavedBbs>,
    newId: () -> String,
    onAdd: (SavedBbs) -> Unit,
    /** The star, given the ways to connect to the board. */
    onToggleFavourite: (List<SavedBbs>) -> Unit,
    /** Opens the editor on an entry that is not saved yet. */
    onEdit: (SavedBbs) -> Unit,
    onBack: () -> Unit,
    /** Held by the caller, like the home screen's. */
    listState: LazyListState,
) {
    val vm: BbsListViewModel = viewModel()
    val shown = vm.shown
    BackHandler { if (shown != null) vm.shown = null else { vm.forgetFault(); onBack() } }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        if (shown != null) {
            Entry(shown, saved, onBack = { vm.shown = null }, onAdd = { onAdd(shown.toSaved(it, newId())) }, onEdit = { onEdit(shown.toSaved(it, newId())) },
                onStar = { onToggleFavourite(listOf(shown.toSaved(it, newId()))) })
        } else {
            Browser(vm, saved, onStar = { onToggleFavourite(it.lines(newId())) }, listState, onBack = { vm.forgetFault(); onBack() })
        }
    }
}

@Composable
private fun TitleRow(title: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹ Back") }
    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Browser(vm: BbsListViewModel, saved: List<SavedBbs>, onStar: (ListedBbs) -> Unit, listState: LazyListState, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val fault by vm.fault.collectAsStateWithLifecycle()
    var noPicker by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.openFile(it) }
    fun pick() {
        vm.forgetFault()
        noPicker = try {
            // Some pickers forget a file's type, so every file is offered; the reader decides.
            picker.launch(arrayOf("*/*"))
            false
        } catch (e: ActivityNotFoundException) {
            true
        }
    }
    val index = state.index
    val filter = vm.filter
    val order = vm.order
    val found = vm.found?.takeIf { it.first === index }?.second
    LaunchedEffect(index, filter, order) { vm.found = withContext(Dispatchers.Default) { index?.let { it to it.find(filter, order) } } }

    LazyColumn(
        state = listState,
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(BBS_LIST_TAG),
        contentPadding = PaddingValues(16.dp),
    ) {
        item(key = "title") { TitleRow(BbsListText.TITLE, onBack) }
        item(key = "file") {
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !state.loaded -> Note(BbsListText.LOADING)
                    index == null -> Note(BbsListText.EMPTY)
                    else -> Note(remember(index) { BbsListText.about(index.list, DateFormat.getDateInstance().format(Date(index.list.openedMs))) })
                }
                if (state.loaded && index == null) {
                    Button(onClick = ::pick, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(BbsListText.OPEN) }
                } else if (index != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = ::pick, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(BbsListText.REPLACE) }
                        TextButton(onClick = vm::remove, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(BbsListText.REMOVE) }
                    }
                }
                val message = if (busy) BbsListText.READING else if (noPicker) BbsListText.NO_PICKER else fault?.let(BbsListText::fault)
                message?.let {
                    Text(
                        it,
                        color = if (busy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
        if (index == null) return@LazyColumn
        item(key = "search") {
            OutlinedTextField(
                value = filter.query,
                onValueChange = { vm.filter = vm.filter.copy(query = it.take(100)) },
                label = { Text(BbsListText.SEARCH) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().testTag(BBS_LIST_SEARCH_TAG),
            )
        }
        item(key = "filters") { Filters(index, filter) { vm.filter = it } }
        item(key = "count") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    found?.let { BbsListText.count(it.size, index.list.boards.size) } ?: BbsListText.LOADING,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (filter != BbsListFilter()) {
                        TextButton(onClick = { vm.filter = BbsListFilter() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(BbsListText.CLEAR) }
                    }
                    SortChip(index.sorts, order) { vm.order = it }
                }
            }
        }
        items(found.orEmpty(), contentType = { "board" }) { b ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).testTag(BBS_LIST_ROW_TAG).clickable(role = Role.Button, onClickLabel = "Details") { vm.shown = b }
                        .heightIn(min = 48.dp).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(b.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = BbsListText.line(b, order.by)
                    if (line.isNotEmpty()) {
                        Text(
                            line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val lines = remember(b) { b.lines("") }
                val here = remember(lines, saved) { SavedBbsList.on(saved, lines) }
                // Without a username it cannot be added from here: the details say so.
                FavouriteStar(
                    b.name, here.any { it.favourite },
                    onClick = { if (here.isEmpty() && !SavedBbsList.canAdd(lines.first())) vm.shown = b else onStar(b) },
                )
            }
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(index: BbsListIndex, f: BbsListFilter, onChange: (BbsListFilter) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip("Software", index.software, f.software) { onChange(f.copy(software = it)) }
        ChoiceChip("Country", index.countries, f.country) { onChange(f.copy(country = it, region = null)) }
        ChoiceChip("Region", index.regions(f.country), f.region) { onChange(f.copy(region = it)) }
        if (index.offersTelnet) FilterChip(selected = f.telnet, onClick = { onChange(f.copy(telnet = !f.telnet)) }, label = { Text("Telnet") })
        if (index.offersSsh) FilterChip(selected = f.ssh, onClick = { onChange(f.copy(ssh = !f.ssh)) }, label = { Text("SSH") })
        for (t in index.topics) {
            val on = t in f.topics
            FilterChip(selected = on, onClick = { onChange(f.copy(topics = if (on) f.topics - t else f.topics + t)) }, label = { Text(t.label) })
        }
    }
}

/** What to sort by, and below it the two directions of that. */
@Composable
private fun SortChip(sorts: List<BbsSort>, order: BbsListOrder, onChange: (BbsListOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun direction(reversed: Boolean) = if (reversed) order.by.reverse else order.by.first
    Box {
        FilterChip(
            selected = false, onClick = { open = true }, label = { Text("Sort: ${order.by.label} ▾") },
            modifier = Modifier.semantics { stateDescription = direction(order.reversed) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun Item(label: String, on: Boolean, to: BbsListOrder) = DropdownMenuItem(
                text = { Text(label) }, onClick = { open = false; onChange(to) },
                leadingIcon = { Text(if (on) "✓" else "", Modifier.clearAndSetSemantics { }) }, modifier = Modifier.semantics { selected = on },
            )
            for (s in sorts) Item(s.label, s == order.by, if (s == order.by) order else BbsListOrder(s))
            HorizontalDivider()
            for (r in listOf(false, true)) Item(direction(r), r == order.reversed, order.copy(reversed = r))
        }
    }
}

/** A filter with a menu. Not shown when the list has nothing to choose from. */
@Composable
private fun ChoiceChip(title: String, choices: List<BbsListIndex.Choice>, selected: String?, onSelect: (String?) -> Unit) {
    if (choices.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        val label = choices.firstOrNull { it.key == selected }?.label
        FilterChip(
            selected = selected != null, onClick = { open = true },
            label = { Text("${label ?: title} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Any") }, onClick = { open = false; onSelect(null) })
            for (c in choices) DropdownMenuItem(text = { Text("${c.label} (${c.count})") }, onClick = { open = false; onSelect(c.key) })
        }
    }
}

@Composable
private fun Entry(
    b: ListedBbs, saved: List<SavedBbs>, onBack: () -> Unit, onAdd: (ssh: Boolean) -> Unit, onEdit: (ssh: Boolean) -> Unit, onStar: (ssh: Boolean) -> Unit,
) {
    // Starts at the line that is pinned, or else saved, so the star here is the one in the list.
    var ssh by remember(b) {
        val here = SavedBbsList.on(saved, b.lines(""))
        mutableStateOf((here.firstOrNull { it.favourite } ?: here.firstOrNull())?.ssh ?: (b.port == 0))
    }
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TitleRow(b.name, onBack)
        if (b.port > 0) Field("Telnet", "${b.host}:${b.port}")
        if (b.sshPort > 0) Field("SSH", "${b.sshHost}:${b.sshPort}" + if (b.sshUser.isEmpty()) "" else ", user ${b.sshUser}")
        Field("Location", BbsListText.place(b))
        Field("Software", b.software)
        Field("Nodes", b.nodes)
        Field("Last updated", b.updated)
        if (b.port > 0 && b.sshPort > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !ssh, onClick = { ssh = false }, label = { Text("Telnet (unencrypted)") })
                FilterChip(selected = ssh, onClick = { ssh = true }, label = { Text("SSH (encrypted)") })
            }
        }
        val entry = remember(b, ssh) { b.toSaved(ssh, "") }
        val here = SavedBbsList.on(saved, listOf(entry))
        val added = here.isNotEmpty()
        val needsUser = !SavedBbsList.canAdd(entry)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onAdd(ssh) }, enabled = !added && !needsUser,
                modifier = Modifier.heightIn(min = 48.dp).testTag(BBS_LIST_ADD_TAG).semantics { liveRegion = LiveRegionMode.Polite },
            ) { Text(if (added) BbsListText.ADDED else BbsListText.ADD) }
            if (!added) OutlinedButton(onClick = { onEdit(ssh) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(BbsListText.ADD_AND_EDIT) }
            FavouriteStar(b.name, here.any { it.favourite }, onClick = { onStar(ssh) }, enabled = added || !needsUser)
        }
        if (needsUser && !added) Note(BbsListText.NEEDS_USER)
        // Plain text: nothing in it can be tapped.
        if (b.description.isNotEmpty()) Text(b.description, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Field(label: String, value: String) {
    if (value.isEmpty()) return
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
