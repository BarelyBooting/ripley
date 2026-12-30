package com.barelybooting.rip.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import com.barelybooting.rip.R
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.barelybooting.rip.data.BbsSection
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.SavedBbsList
import com.barelybooting.rip.session.GraphicsMode

const val HOME_TAG = "home-screen"
/** The home screen's lazy list: tests scroll it to a node, since rows off screen are not composed. */
const val HOME_LIST_TAG = "home-list"
const val BBS_CARD_TAG = "bbs-card"
const val SETTINGS_BUTTON_TAG = "home-settings"
const val ADD_BBS_TEXT = "Add BBS"

private fun GraphicsMode.short() = when (this) {
    GraphicsMode.RIP_154 -> "RIP 1.54"
    GraphicsMode.RIP_20 -> "RIP 2.0"
    GraphicsMode.RIP_20X -> "RIP 2.0 with extras"
    GraphicsMode.SIXEL -> "ANSI + Sixel"
    GraphicsMode.ANSI_ONLY -> "ANSI only"
}

/** One row of the saved list, a section title or a board, with its stable lazy-list key. */
internal sealed interface HomeRow {
    val key: String
    data class Title(val section: BbsSection) : HomeRow { override val key: String get() = "section-${section.name}" }
    data class Board(val bbs: SavedBbs, override val key: String) : HomeRow
}

/** The sections of [profiles] as one flat list. Keys are unique even if a stored list repeats an id. */
internal fun homeRows(profiles: List<SavedBbs>): List<HomeRow> {
    val seen = HashMap<String, Int>()
    return SavedBbsList.sections(profiles).flatMap { (section, boards) ->
        listOf<HomeRow>(HomeRow.Title(section)) + boards.map { b ->
            val n = seen.merge(b.id, 1, Int::plus)!!
            HomeRow.Board(b, if (n == 1) "bbs-${b.id}" else "bbs-${b.id}#$n")
        }
    }
}

/**
 * Home: the saved BBS list. One tap connects (SSH asks for the password in a masked, secure dialog, unless the board
 * is set to log in with the SSH key; Telnet shows
 * the cleartext warning before a board's first call). Favorites are pinned on top, then recent, then the rest.
 */
@Composable
fun HomeScreen(
    profiles: List<SavedBbs>?,
    onConnect: (SavedBbs, password: String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (SavedBbs) -> Unit,
    onDelete: (SavedBbs) -> Unit,
    onToggleFavourite: (SavedBbs) -> Unit,
    onDemo: () -> Unit,
    onAbout: () -> Unit,
    onSettings: () -> Unit = {},
    onReport: (SavedBbs) -> Unit = {},
    /** #22: false for a blocked host; the caller then says so instead of connecting. */
    canConnect: (SavedBbs) -> Boolean = { true },
    /** Held by the caller so the scroll position is still there on return. */
    listState: LazyListState = rememberLazyListState(),
) {
    var askPassword by remember { mutableStateOf<SavedBbs?>(null) }
    var askTelnet by remember { mutableStateOf<SavedBbs?>(null) }
    var askDelete by remember { mutableStateOf<SavedBbs?>(null) }

    fun tap(b: SavedBbs) {
        if (!canConnect(b)) return
        when {
            b.asksAboutTelnet -> askTelnet = b
            !b.ssh -> onConnect(b, "")
            b.appIdentity -> onConnect(b, "")
            else -> askPassword = b
        }
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding().testTag(HOME_TAG), contentAlignment = Alignment.TopCenter) {
        val rows = remember(profiles) { profiles?.let(::homeRows).orEmpty() }
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(HOME_LIST_TAG),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title") {
                // The name in ANSI-style block letters. On its own black, so it reads in every theme.
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.Black).padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        ImageBitmap.imageResource(R.drawable.ripley_logo),
                        contentDescription = "RIPley",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().semantics { heading() },
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
            item(key = "tagline") {
                Text(
                    "A modern Android terminal for classic bulletin board systems.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "add") {
                Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(ADD_BBS_TEXT) }
            }

            when {
                profiles == null -> item(key = "loading") {
                    Text("Loading saved BBSes…", style = MaterialTheme.typography.bodyMedium)
                }
                profiles.isEmpty() -> item(key = "empty") {
                    Text(
                        "No saved BBSes yet. Tap Add BBS and enter its host and port. It stays here for one-tap " +
                            "connects. Passwords are never saved.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> items(rows, key = { it.key }, contentType = { it is HomeRow.Board }) { row ->
                    when (row) {
                        is HomeRow.Title -> Text(
                            row.section.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                        )
                        is HomeRow.Board -> {
                            val b = row.bbs
                            BbsCard(b, onTap = { tap(b) }, onEdit = { onEdit(b) }, onDelete = { askDelete = b },
                                onToggleFavourite = { onToggleFavourite(b) }, onReport = { onReport(b) })
                        }
                    }
                }
            }

            item(key = "settings") {
                TextButton(onClick = onSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SETTINGS_BUTTON_TAG)) {
                    Text(SettingsText.TITLE)
                }
            }
            item(key = "demo-about") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Kept low-key (0.9.0): text buttons, so Add BBS and the saved list stay the main things on screen.
                    TextButton(onClick = onDemo, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Offline graphics demo")
                    }
                    TextButton(onClick = onAbout, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("About and licenses")
                    }
                }
            }
        }
    }

    askPassword?.let { b ->
        MaskedEntryDialog(
            title = "Connect to ${b.displayName}",
            label = "SSH password (not saved)",
            explanation = "Step 1 of 2, SSH: signs in to the server as ${b.sshUser}. Used for this connection only, " +
                "never stored. Step 2 is the BBS's own login, which it asks for in the terminal.",
            sendLabel = "Connect",
            allowNoEnter = false,
            onSend = { pw, _ -> askPassword = null; onConnect(b, pw) },
            onCancel = { askPassword = null },
        )
    }
    askTelnet?.let { b ->
        TelnetWarningDialog(onConnect = { askTelnet = null; onConnect(b, "") }, onCancel = { askTelnet = null })
    }
    askDelete?.let { b ->
        AlertDialog(
            onDismissRequest = { askDelete = null },
            title = { Text("Delete ${b.displayName}?") },
            text = {
                Text(
                    "The saved entry and its last-connection record are removed from this phone." + if (!b.ssh) "" else
                        " A trusted SSH host key for ${b.host}:${b.port} is kept, so reconnecting later still checks " +
                            "the same identity. To remove trusted keys, use Clear connection data under About.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { askDelete = null; onDelete(b) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { askDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BbsCard(
    b: SavedBbs,
    onTap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleFavourite: () -> Unit,
    onReport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().testTag(BBS_CARD_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = "Connect", onClick = onTap)
                    .semantics { contentDescription = "Connect to ${b.displayName}" }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(b.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${b.host}:${b.port}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val proto = if (b.ssh) "SSH" else "Telnet (unencrypted)"
                val who = buildList {
                    if (b.ssh && b.sshUser.isNotEmpty()) add("user ${b.sshUser}")
                    if (b.ssh && b.appIdentity) add(SshKeyText.CARD)
                    if (b.bbsHandle.isNotEmpty()) add("handle ${b.bbsHandle}")
                }.joinToString(" · ")
                Text(
                    listOf(proto, b.graphics.short(), who).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onToggleFavourite,
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = if (b.favourite) "Unpin ${b.displayName}" else "Pin ${b.displayName} to Favorites"
                    stateDescription = if (b.favourite) "Pinned" else "Not pinned"
                },
            ) { Text(if (b.favourite) "★" else "☆", style = MaterialTheme.typography.titleLarge) }
            Box {
                TextButton(
                    onClick = { menu = true },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "More for ${b.displayName}" },
                ) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete…") }, onClick = { menu = false; onDelete() })
                    DropdownMenuItem(text = { Text("Report this board…") }, onClick = { menu = false; onReport() })
                }
            }
        }
    }
}
