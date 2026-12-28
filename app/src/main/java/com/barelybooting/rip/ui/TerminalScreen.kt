package com.barelybooting.rip.ui

import android.app.Activity
import android.content.res.Configuration
import android.content.ContextWrapper
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.barelybooting.rip.session.RipTextWindow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.Cells
import com.barelybooting.rip.session.ComposerHistory
import com.barelybooting.rip.session.InputMode
import com.barelybooting.rip.session.MaskedSend
import com.barelybooting.rip.session.PasswordPrompt
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.StatusKind
import com.barelybooting.rip.session.StatusText
import com.barelybooting.rip.session.TerminalFrame
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/** Where the 640x400 RIP picture sits in the view, with 4:3 aspect and letterboxing. */
private fun ripRect(w: Float, h: Float, split: Boolean): Rect {
    val b = RipGeometry.box(w, h, split)   // pure function, covered by RipGeometryTest
    return Rect(b.left, b.top, b.right, b.bottom)
}

private fun keyText(e: androidx.compose.ui.input.key.KeyEvent): String? {
    if (e.isCtrlPressed) {
        // Hardware Ctrl plus a letter or punctuation key: the base character, then its control code.
        val base = e.nativeKeyEvent.getUnicodeChar(0)
        if (base != 0) TerminalKeys.ctrl(base.toChar())?.let { return it }
    }
    val esc = TerminalKeys.ESC
    val named = when (e.key) {
        Key.Enter, Key.NumPadEnter -> "\r"
        Key.Backspace -> "\b"
        Key.Escape -> esc
        Key.Tab -> "\t"
        Key.DirectionUp -> "$esc[A"
        Key.DirectionDown -> "$esc[B"
        Key.DirectionLeft -> "$esc[D"
        Key.DirectionRight -> "$esc[C"
        Key.MoveHome -> "$esc[H"
        Key.MoveEnd -> "$esc[F"
        Key.PageUp -> "$esc[5~"
        Key.PageDown -> "$esc[6~"
        Key.Insert -> "$esc[2~"
        Key.Delete -> "$esc[3~"
        Key.F1 -> "${esc}OP"
        Key.F2 -> "${esc}OQ"
        Key.F3 -> "${esc}OR"
        Key.F4 -> "${esc}OS"
        Key.F5 -> "$esc[15~"
        Key.F6 -> "$esc[17~"
        Key.F7 -> "$esc[18~"
        Key.F8 -> "$esc[19~"
        Key.F9 -> "$esc[20~"
        Key.F10 -> "$esc[21~"
        else -> null
    }
    return named ?: e.nativeKeyEvent.unicodeChar.takeIf { it != 0 }?.let { Character.toString(it) }
}

private val RAIL_WIDTH = 190.dp

/** Test tags for the device tests. */
const val KEYBOARD_BUTTON_TAG = "keyboard-button"
const val INPUT_TAG = "terminal-input"
const val TERMINAL_TAG = "terminal-area"
const val INPUT_MODE_TAG = "input-mode"
const val MASKED_BUTTON_TAG = "masked-button"
const val HISTORY_BUTTON_TAG = "history-button"
const val HISTORY_ITEM_TAG = "history-item"
const val CONTROLS_TOGGLE_TAG = "controls-toggle"
const val FIT_BUTTON_TAG = "fit-button"
const val PASTE_BUTTON_TAG = "paste-button"
const val PASTE_PREVIEW_TAG = "paste-preview"
const val DISCONNECT_TAG = "disconnect-button"
/** rc7 tags. */
const val DISCONNECT_CONFIRM_TAG = "disconnect-confirm"
const val DISCONNECT_STAY_TAG = "disconnect-stay"
const val STATUS_TAG = "status-line"
const val STATUS_FULL_TAG = "status-full"
const val VIEW_MODE_TAG = "view-mode"
const val CTRL_TAG = "ctrl-key"
const val ARROWS_TAG = "arrow-keys"
const val SESSION_PANEL_TAG = "session-panel"
/** 0.9.0 tag: the whole key bar (all its rows). */
const val KEY_BAR_TAG = "key-bar"
const val TOOLS_BUTTON_TAG = "tools-button"
const val TOOLS_PANEL_TAG = "tools-panel"

/** State descriptions of the RIP/ANSI view choice (rc7). */
const val VIEW_RIP_STATE = "RIP graphics view"
const val VIEW_ANSI_STATE = "ANSI text view"

/** State descriptions of the input-mode toggle (read by the device tests). */
const val MODE_IMMEDIATE_STATE = "Instant keys: each key is sent at once"
const val MODE_COMPOSE_STATE = "Compose: type a line, then Send"

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** What the view shows for this frame (ScreenLayout, covered by ScreenLayoutTest). */
private fun screenMode(frame: TerminalFrame?, forceText: Boolean, manualGraphics: Boolean): ScreenMode =
    if (frame == null) {
        ScreenMode.TEXT
    } else {
        ScreenLayout.mode(frame.rip, frame.bitmap != null, frame.ripScene, frame.textWindow != null, forceText, manualGraphics)
    }

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(vm: SessionViewModel, onReport: (() -> Unit)? = null, board: com.barelybooting.rip.data.SavedBbs? = null) {
    val status by vm.status.collectAsStateWithLifecycle()
    val frame by vm.frame.collectAsStateWithLifecycle()
    val forceText by vm.forceText.collectAsStateWithLifecycle()
    val manualGraphics by vm.manualGraphics.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var ctrlArmed by remember { mutableStateOf(false) }
    var moreKeys by rememberSaveable { mutableStateOf(false) }
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var inputMode by rememberSaveable { mutableStateOf(InputMode.IMMEDIATE) }
    var controlsHidden by rememberSaveable { mutableStateOf(false) }
    var maskedOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    val extras = remember { SessionExtras() } // 1.0: session file and quick texts (SessionLogControls.kt)
    // rc7: Disconnect (button or Back) asks first while a BBS session is live; the status line opens whole on a tap.
    var askDisconnect by remember { mutableStateOf(false) }
    var statusOpen by remember { mutableStateOf(false) }
    var scrollbackOpen by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf<PasteText.Ready?>(null) }
    var pasteEmpty by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(Zoom()) }
    // Memory only, and gone when the session screen leaves the composition (disconnect).
    val history = remember { ComposerHistory() }
    var historyEntries by remember { mutableStateOf(emptyList<String>()) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    var raise by remember { mutableStateOf(KeyboardRaise()) }
    var immediateView by remember { mutableStateOf<TerminalInputView?>(null) }

    val atPasswordPrompt = remember(frame) {
        frame?.let { PasswordPrompt.detect(PasswordPrompt.rows(it.chars, it.cols), it.cursorRow) } ?: false
    }
    // The composer hides its text while the screen asks for a password, and keeps that line out of history.
    val composerMasked = atPasswordPrompt
    if (composerMasked && input.isNotEmpty()) SecureWindow()

    // A BBS session should not sleep the screen. Scoped to this screen, so the home screen and About can sleep.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // The system's own answer (the IME inset) is the only thing that says the keyboard is up.
    LaunchedEffect(imeVisible) { raise = if (imeVisible) raise.imeShown() else raise.imeHidden() }
    // A RIP menu is driven by touch: when a drawn RIP screen arrives, lower the soft keyboard so the picture gets
    // the room. "Keyboard" in the top bar brings it back with one tap. Only on the change into a picture, so a
    // keyboard raised on purpose over a RIP screen stays up.
    val screen = screenMode(frame, forceText, manualGraphics)
    val pictureShown = screen != ScreenMode.TEXT
    // rc6: the keyboard follows the screen (KeyboardFollow): down for a RIP picture, up for a text screen, after the
    // screen kind has held for SETTLE_MS. A hand-made show or hide sticks until the kind next changes. Only while
    // connected, so a failed connection's message is not covered.
    var follow by remember { mutableStateOf(KeyboardFollow()) }
    val connected = StatusText.kind(status) == StatusKind.CONNECTED
    var lastIme by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(imeVisible) {
        if (lastIme != null && lastIme != imeVisible) follow = follow.imeChanged(imeVisible)
        lastIme = imeVisible
    }
    LaunchedEffect(pictureShown, connected, frame != null) {
        if (!connected || frame == null) return@LaunchedEffect
        follow = follow.screen(text = !pictureShown)
        delay(KeyboardFollow.SETTLE_MS)
        val want = follow.wanted ?: return@LaunchedEffect
        if (want && !imeVisible) {
            // One quiet attempt. Not through KeyboardRaise: its retries end in the "No on-screen keyboard appeared"
            // notice, which is for a press of Keyboard; shown for an automatic raise it moved the terminal under a
            // finger (TouchDeviceTest, rc6 build 6b90b04).
            follow = follow.applying(true)
            val iv = immediateView
            if (inputMode == InputMode.IMMEDIATE && iv != null) {
                iv.showKeyboard()
            } else {
                runCatching { inputFocus.requestFocus() }
                keyboard?.show()
            }
        } else if (!want && imeVisible) {
            follow = follow.applying(false)
            keyboard?.hide()
            immediateView?.hideKeyboard()
        }
    }
    // Hardware keys (an attached keyboard, adb input) need a focused terminal before anyone taps "Keyboard". Without
    // this the invisible input view held no focus, the first Enter went to the first focusable control (Disconnect)
    // and the session closed (found 2026-12-13 against the local board). Focus only; the soft keyboard stays down.
    LaunchedEffect(immediateView, inputMode) {
        if (inputMode == InputMode.IMMEDIATE) immediateView?.requestFocus()
    }
    // One attempt per (phase, attempt): focus the input (the composer, or the invisible immediate-mode input), let the
    // focus and input session settle for a frame, ask for the keyboard, then wait for the inset.
    LaunchedEffect(raise.phase, raise.attempt) {
        if (raise.phase == KeyboardPhase.RAISING) {
            val iv = immediateView
            if (inputMode == InputMode.IMMEDIATE && iv != null) {
                iv.requestFocus()
                withFrameNanos { }
                iv.showKeyboard()
            } else {
                runCatching { inputFocus.requestFocus() }
                withFrameNanos { }
                keyboard?.show()
            }
            delay(KeyboardRaise.ATTEMPT_WINDOW_MS)
            raise = raise.attemptTimedOut()
        }
    }

    fun typed(new: String) {
        val step = TerminalKeys.applyCtrl(ctrlArmed, input, new)
        input = step.input
        ctrlArmed = step.armed
        step.send?.let(vm::sendRaw)
    }

    fun submit(enter: Boolean) {
        val text = input
        input = ""
        if (history.record(text, masked = composerMasked, atPasswordPrompt = atPasswordPrompt)) {
            historyEntries = history.entries
        }
        // The line was hidden because the frame asked for a password: it stays hidden even if the board has moved on.
        if (composerMasked) vm.sendMasked(MaskedSend.payload(text, enter)) else vm.send(text, enter)
    }

    val kind = StatusText.kind(status)
    val statusText = StatusText.friendly(status)
    val onKeyboard: () -> Unit = {
        if (imeVisible) {
            // rc7: the same button lowers the keyboard, so overriding the automatic choice is one tap either way.
            follow = follow.userHides()
            raise = KeyboardRaise()
            keyboard?.hide()
            immediateView?.hideKeyboard()
        } else {
            follow = follow.userShows()
            raise = raise.requested(imeVisible)
            if (raise.phase == KeyboardPhase.SHOWN) {
                if (inputMode == InputMode.IMMEDIATE) immediateView?.requestFocus() else runCatching { inputFocus.requestFocus() }
            }
        }
    }
    // rc7: ending a live session asks first. Back reaches this only with the keyboard down: while it is up, the
    // system spends Back on hiding it. A host-key dialog takes Back itself (its refusal), before this handler.
    val onDisconnect: () -> Unit = {
        if (SessionControls.confirmsDisconnect(status)) askDisconnect = true else vm.disconnect()
    }
    BackHandler(enabled = !askDisconnect) { onDisconnect() }
    val onKey: (String) -> Unit = { vm.sendRaw(it) }
    val ctrlChip: @Composable (Modifier) -> Unit = { m ->
        // rc7: the one-shot latch is unmistakable when on: filled, bold and labelled "CTRL ON" (not colour alone).
        KeyCell(
            label = SessionControls.ctrlLabel(ctrlArmed),
            onClick = { ctrlArmed = !ctrlArmed },
            selected = ctrlArmed,
            modifier = m.testTag(CTRL_TAG).semantics {
                contentDescription = "Control modifier"
                stateDescription = if (ctrlArmed) "Armed: the next typed letter is sent as a control code" else "Off"
            },
        )
    }
    val moreChip: @Composable (Modifier) -> Unit = { m ->
        KeyCell(
            label = "Fn",
            onClick = { moreKeys = !moreKeys },
            selected = moreKeys,
            modifier = m.semantics {
                contentDescription = "Function and navigation keys"
                stateDescription = if (moreKeys) "Shown" else "Hidden"
            },
        )
    }
    // rc7: the typing mode reads as a state ("Typing: Instant"), outlined like the view choice beside it; a tap
    // switches it. rc6's bare "Instant" next to "ANSI" (which named the view you would switch TO) read as two
    // unrelated words.
    val modeButton: @Composable () -> Unit = {
        OutlinedButton(
            onClick = {
                inputMode = if (inputMode == InputMode.IMMEDIATE) InputMode.COMPOSE else InputMode.IMMEDIATE
                raise = KeyboardRaise()
            },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier.testTag(INPUT_MODE_TAG).semantics {
                contentDescription = "Typing mode"
                stateDescription = if (inputMode == InputMode.IMMEDIATE) MODE_IMMEDIATE_STATE else MODE_COMPOSE_STATE
            },
        ) {
            Text("Typing: ", style = MaterialTheme.typography.labelMedium)
            Text(if (inputMode == InputMode.IMMEDIATE) "Instant" else "Compose", fontWeight = FontWeight.Bold)
        }
    }
    // rc7: RIP or ANSI as a two-way choice with the current one filled in.
    val viewChoice: @Composable () -> Unit = {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.testTag(VIEW_MODE_TAG).semantics {
                contentDescription = "Screen view"
                stateDescription = if (forceText) VIEW_ANSI_STATE else VIEW_RIP_STATE
            },
        ) {
            SegmentedButton(
                selected = !forceText,
                onClick = { if (forceText) vm.toggleForceText() },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.semantics { contentDescription = "Show RIP graphics" },
            ) { Text("RIP") }
            SegmentedButton(
                selected = forceText,
                onClick = { if (!forceText) vm.toggleForceText() },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.semantics { contentDescription = "Show ANSI text only" },
            ) { Text("ANSI") }
        }
    }

    // Landscape is full screen: the system bars hide while the terminal is wide, and come back on leaving it.
    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        // The side rail: landscape phones, tablets, unfolded foldables.
        val panel = SessionControls.panel(
            maxWidth.value, maxHeight.value,
            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE,
        )
        val wide = panel == SessionControls.Panel.RAIL
        val boxWidth = maxWidth
        val activity = view.context.findActivity()
        DisposableEffect(wide, activity) {
            val window = activity?.window
            val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
            if (wide && ctl != null) {
                ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctl.hide(WindowInsetsCompat.Type.systemBars())
            }
            onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
        }
        val statusLine: @Composable () -> Unit = {
            // A failed or ended connection is always shown whole (rc6); any other status shows up to two lines and
            // opens whole on a tap (rc7: "Connected · <long hostname>:..." was cut, screenshot 09).
            val whole = wide || kind == StatusKind.FAILED || kind == StatusKind.ENDED
            StatusLine(statusText, kind, full = whole, short = if (wide) null else SessionControls.shortStatus(statusText, board?.displayName), onOpen = { statusOpen = true })
            if (raise.phase == KeyboardPhase.UNAVAILABLE) {
                Text(
                    "No on-screen keyboard appeared. Use a hardware keyboard, or turn the on-screen one on in settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        // Compact session controls: small text buttons (the touch target stays 48 dp through Material's minimum
        // interactive size), never scrolled out of reach.
        val small = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
        // 0.9.0: with the session controls, where its full name fits (it was a key on the scrolling bar in rc7).
        val maskedButton: @Composable () -> Unit = {
            TextButton(
                onClick = { maskedOpen = true },
                contentPadding = small,
                modifier = Modifier.testTag(MASKED_BUTTON_TAG).semantics {
                    contentDescription = "Enter a password, hidden"
                },
            ) { Text("Password", maxLines = 1) }
        }
        // rc7: Disconnect has its own place, at the end of the status line, away from Ctrl and Enter (the key bar and
        // the keyboard at the bottom), outlined in the error colour, and it asks before ending a live session.
        val disconnectButton: @Composable () -> Unit = {
            // 0.9.0: reads "Close" once the session has ended (rc7 kept "Disconnect" after "Remote disconnected"),
            // and only the live-session form uses the error colour.
            val live = SessionControls.confirmsDisconnect(status)
            OutlinedButton(
                onClick = onDisconnect,
                contentPadding = small,
                colors = if (live) {
                    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.outlinedButtonColors()
                },
                modifier = Modifier.testTag(DISCONNECT_TAG),
            ) { Text(SessionControls.endButtonLabel(status), maxLines = 1) }
        }
        val fitButton: @Composable () -> Unit = {
            TextButton(
                onClick = { zoom = Zoom() },
                contentPadding = small,
                modifier = Modifier.testTag(FIT_BUTTON_TAG).semantics {
                    contentDescription = "Fit the screen (undo zoom)"
                },
            ) { Text("Fit") }
        }
        val live = SessionControls.confirmsDisconnect(status)
        val onPaste: () -> Unit = {
            // Read only now, on the tap. Nothing is sent before the user has seen it (PasteDialog).
            paste = TerminalClipboard.read(view.context)?.let(PasteText::prepare)
            pasteEmpty = paste == null
        }
        val controls: @Composable () -> Unit = {
            viewChoice()
            modeButton()
            maskedButton()
            TextButton(
                onClick = onKeyboard,
                contentPadding = small,
                modifier = Modifier.testTag(KEYBOARD_BUTTON_TAG).semantics {
                    contentDescription = "Keyboard"
                    stateDescription = raise.describe()
                },
            ) { Text(if (imeVisible) "Hide keyboard" else "Keyboard") }
            TextButton(
                onClick = { scrollbackOpen = true },
                contentPadding = small,
                modifier = Modifier.testTag(SCROLLBACK_BUTTON_TAG),
            ) { Text(ScrollbackWords.BUTTON, maxLines = 1) }
            TextButton(
                onClick = onPaste,
                contentPadding = small,
                modifier = Modifier.testTag(PASTE_BUTTON_TAG),
            ) { Text(PasteText.BUTTON, maxLines = 1) }
            // XMODEM and YMODEM have to be started by hand; ZMODEM starts by itself. Only while a BBS session is live.
            if (SessionControls.confirmsDisconnect(status)) {
                TextButton(
                    onClick = vm::openTransferMenu,
                    contentPadding = small,
                    modifier = Modifier.testTag(TRANSFER_BUTTON_TAG).semantics { contentDescription = TransferText.MENU_TITLE },
                ) { Text(TransferText.BUTTON, maxLines = 1) }
            }
            // #22: "Report this board" during a BBS session (not the offline demo).
            if (onReport != null) {
                SessionExtraButtons(vm, extras, small)
                TextButton(
                    onClick = onReport,
                    contentPadding = small,
                    modifier = Modifier.testTag(REPORT_BUTTON_TAG).semantics { contentDescription = ReportText.TITLE },
                ) { Text("Report", maxLines = 1) }
            }
            if (zoom.zoomed) fitButton()
        }
        val keyButtons: @Composable (List<KeyDef>) -> Unit = { keys ->
            keys.forEach { k ->
                KeyCell(
                    label = k.label,
                    onClick = { onKey(k.data) },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp).semantics { contentDescription = k.description },
                )
            }
        }
        val promptHint: @Composable () -> Unit = {
            if (atPasswordPrompt) {
                Text(
                    "Password prompt: tap Password to type it hidden.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        val composer: @Composable () -> Unit = {
            if (inputMode == InputMode.COMPOSE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        TextButton(
                            onClick = { historyOpen = true },
                            enabled = historyEntries.isNotEmpty(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag(HISTORY_BUTTON_TAG).semantics {
                                contentDescription = "Recall a sent line"
                            },
                        ) { Text("⌃") }
                        DropdownMenu(expanded = historyOpen, onDismissRequest = { historyOpen = false }) {
                            historyEntries.asReversed().forEach { line ->
                                DropdownMenuItem(
                                    text = { Text(line, maxLines = 1) },
                                    onClick = { input = line; historyOpen = false },
                                    modifier = Modifier.testTag(HISTORY_ITEM_TAG),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = ::typed,
                        placeholder = { Text(if (composerMasked) "Password (hidden)" else "Type a message, then Send") },
                        singleLine = true,
                        visualTransformation = if (composerMasked) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (composerMasked) KeyboardType.Password else KeyboardType.Text,
                            imeAction = ImeAction.Send,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(onSend = { submit(true) }),
                        modifier = Modifier.weight(1f).focusRequester(inputFocus).testTag(INPUT_TAG)
                            .semantics { contentDataType = ContentDataType.None },
                    )
                    Button(onClick = { submit(true) }, label = "Send")
                }
            }
        }
        val arrowKeys: @Composable () -> Unit = {
            Row(Modifier.testTag(ARROWS_TAG), verticalAlignment = Alignment.CenterVertically) {
                TerminalKeys.ARROWS.forEach { k ->
                    KeyCell(k.label, { onKey(k.data) }, Modifier.width(44.dp).semantics { contentDescription = k.description })
                }
            }
        }
        // 1.0 portrait controls, the layout the owner asked for (2026-12-27): a session bar, and under it one strip of
        // keys that scrolls sideways, both right above the keyboard. Everything else is behind the grid button.
        val keyboardButton: @Composable () -> Unit = {
            BarButton(
                ToolIcons.Keyboard, onKeyboard,
                Modifier.testTag(KEYBOARD_BUTTON_TAG).semantics {
                    contentDescription = "Keyboard"
                    stateDescription = raise.describe()
                },
            )
        }
        val sessionExtras: @Composable () -> Unit = {
            if (savingNow(vm)) {
                val saving by vm.saving.collectAsStateWithLifecycle()
                TextButton(onClick = { extras.file = true }, contentPadding = small) {
                    Text(SessionLogText.button(saving), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
            if (zoom.zoomed) fitButton()
        }
        // Reads "Close" once the session has ended; a cross while it runs, and it asks first.
        val endButton: @Composable () -> Unit = {
            val c = MaterialTheme.colorScheme
            val end = SessionControls.endButtonLabel(status)
            Box(
                Modifier.heightIn(min = 40.dp).widthIn(min = BAR_HEIGHT).testTag(DISCONNECT_TAG)
                    .clickable(role = Role.Button, onClick = onDisconnect).semantics { contentDescription = end },
                contentAlignment = Alignment.Center,
            ) {
                if (live) {
                    Icon(ToolIcons.Close, contentDescription = null, tint = c.error, modifier = Modifier.size(22.dp))
                } else {
                    Text(end, color = c.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
        val toolsButton: @Composable () -> Unit = {
            BarButton(
                ToolIcons.More, { toolsOpen = !toolsOpen },
                Modifier.testTag(TOOLS_BUTTON_TAG).semantics {
                    contentDescription = "More controls"
                    stateDescription = if (toolsOpen) "Shown" else "Hidden"
                },
                selected = toolsOpen,
            )
        }
        val sessionBar: @Composable () -> Unit = {
            val c = MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                keyboardButton()
                Row(
                    Modifier.weight(1f).padding(vertical = 4.dp).clip(CAP).background(c.surfaceContainerHighest),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) { if (atPasswordPrompt) promptHint() else statusLine() }
                    sessionExtras()
                    endButton()
                }
                toolsButton()
            }
        }
        // Part of the layout, not a popup: a popup would take the focus and lower the keyboard.
        val toolsPanel: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag(TOOLS_PANEL_TAG)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    viewChoice()
                    modeButton()
                }
                Row(Modifier.fillMaxWidth()) {
                    val cell = Modifier.weight(1f)
                    ToolCell(
                        ScrollbackWords.BUTTON, ToolIcons.LinesUp, { toolsOpen = false; scrollbackOpen = true },
                        cell.testTag(SCROLLBACK_BUTTON_TAG),
                    )
                    // XMODEM and YMODEM have to be started by hand; ZMODEM starts by itself.
                    ToolCell(
                        TransferText.BUTTON, ToolIcons.Transfer, { toolsOpen = false; vm.openTransferMenu() },
                        cell.testTag(TRANSFER_BUTTON_TAG).semantics { contentDescription = TransferText.MENU_TITLE },
                        enabled = live,
                    )
                    if (onReport != null) {
                        val saving = savingNow(vm)
                        ToolCell(
                            if (saving) "Saving" else "Save session", ToolIcons.Save, { toolsOpen = false; extras.file = true },
                            cell.testTag(SAVE_SESSION_TAG), selected = saving, enabled = saving || live,
                        )
                        ToolCell(
                            QuickTextWords.BUTTON, ToolIcons.Quick, { toolsOpen = false; extras.quick = true },
                            cell.testTag(QUICK_BUTTON_TAG),
                        )
                        ToolCell(
                            "Report", ToolIcons.Report, { toolsOpen = false; onReport() },
                            cell.testTag(REPORT_BUTTON_TAG).semantics { contentDescription = ReportText.TITLE },
                        )
                    }
                }
            }
        }
        val keyStrip: @Composable () -> Unit = {
            val scroll = rememberScrollState()
            // The board asks for a password: its button is the first on the strip, so bring it back into view.
            LaunchedEffect(atPasswordPrompt) { if (atPasswordPrompt) scroll.animateScrollTo(0) }
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(scroll)
                    .padding(horizontal = 4.dp).testTag(KEY_BAR_TAG),
            ) {
                StripKey(
                    if (atPasswordPrompt) "Password" else null, { maskedOpen = true },
                    Modifier.testTag(MASKED_BUTTON_TAG).semantics { contentDescription = "Enter a password, hidden" },
                    icon = ToolIcons.Password, selected = atPasswordPrompt,
                )
                val keys: @Composable (List<KeyDef>) -> Unit = { list ->
                    list.forEach { k ->
                        val arrow = ToolIcons.arrow(k.label)
                        StripKey(if (arrow == null) k.label else null, { onKey(k.data) }, Modifier.semantics { contentDescription = k.description }, icon = arrow)
                    }
                }
                // The order fits a phone 360 dp wide: Ctrl stays clear of the cross above it, and all four arrows show unscrolled.
                keys(TerminalKeys.ROW_ONE.take(1))
                StripKey(
                    SessionControls.ctrlLabel(ctrlArmed), { ctrlArmed = !ctrlArmed },
                    Modifier.testTag(CTRL_TAG).semantics {
                        contentDescription = "Control modifier"
                        stateDescription = if (ctrlArmed) "Armed: the next typed letter is sent as a control code" else "Off"
                    },
                    selected = ctrlArmed,
                )
                keys(TerminalKeys.ROW_ONE.drop(1))
                Row(Modifier.testTag(ARROWS_TAG)) { keys(TerminalKeys.ARROWS) }
                StripKey(
                    null, onPaste, Modifier.testTag(PASTE_BUTTON_TAG).semantics { contentDescription = PasteText.BUTTON },
                    icon = ToolIcons.Paste,
                )
                keys(TerminalKeys.ROW_TWO)
                keys(TerminalKeys.FUNCTION)
            }
        }
        val terminal: @Composable (Modifier) -> Unit = { m ->
            // Clipped: the view never draws outside its slot, whatever the zoom or a bad measurement.
            Box(m.clipToBounds()) {
                TerminalArea(
                    frame = frame,
                    screen = screen,
                    zoom = zoom,
                    onZoom = { zoom = it },
                    followCursor = imeVisible,
                    onTap = vm::tap,
                    onKey = onKey,
                    modifier = Modifier.fillMaxSize(),
                )
                // The invisible immediate-mode input. 1 dp, transparent; it only holds focus and the IME connection.
                AndroidView(
                    factory = { ctx -> TerminalInputView(ctx, onSend = onKey).also { immediateView = it } },
                    update = {
                        it.onSend = onKey
                        it.ctrlArmed = { ctrlArmed }
                        it.setCtrlArmed = { a -> ctrlArmed = a }
                    },
                    modifier = Modifier.size(1.dp).graphicsLayer { alpha = 0f },
                )
            }
        }

        // A short landscape screen: one row, the key strip between the buttons. A plain live connection needs no
        // status line there; anything else it has to say goes above the row, and only while it lasts.
        val oneRowBar: @Composable () -> Unit = {
            if (atPasswordPrompt) promptHint()
            else if (kind != StatusKind.CONNECTED || raise.phase == KeyboardPhase.UNAVAILABLE) statusLine()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                keyboardButton()
                Box(Modifier.weight(1f)) { keyStrip() }
                sessionExtras()
                endButton()
                toolsButton()
            }
        }

        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxSize()) {
                        terminal(Modifier.weight(1f).fillMaxWidth())
                        if (!controlsHidden) { promptHint(); composer() }
                    }
                    if (controlsHidden) {
                        val saving = savingNow(vm)
                        TextButton(
                            onClick = { controlsHidden = false },
                            modifier = Modifier.align(Alignment.TopEnd).heightIn(min = 48.dp)
                                .testTag(CONTROLS_TOGGLE_TAG)
                                .background(Color(0x99000000))
                                .semantics { contentDescription = if (saving) SessionLogText.HIDDEN_MARK else "Show controls" },
                        ) { Text(if (saving) "● ☰" else "☰", color = Color.White) }
                    }
                }
                if (!controlsHidden) {
                    Column(
                        Modifier.width(RAIL_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        statusLine()
                        disconnectButton()
                        TextButton(
                            onClick = { controlsHidden = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag(CONTROLS_TOGGLE_TAG).semantics {
                                contentDescription = "Hide controls for full screen"
                            },
                        ) { Text("Hide controls ›") }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) { controls() }
                        promptHint()
                        Column(Modifier.fillMaxWidth().testTag(KEY_BAR_TAG)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                ctrlChip(Modifier.defaultMinSize(minWidth = 64.dp))
                                keyButtons(TerminalKeys.ROW_ONE)
                                keyButtons(TerminalKeys.ROW_TWO)
                                moreChip(Modifier.defaultMinSize(minWidth = 48.dp))
                                if (moreKeys) keyButtons(TerminalKeys.FUNCTION)
                            }
                            arrowKeys()
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                // rc7 portrait: the picture (or 80x25 text) at the top at its own shape, then the status line with
                // Disconnect at its end, then the view, typing and keyboard controls, all in the space below the
                // picture that rc6 left black; the key bar stays at the bottom (at the thumb, right above the
                // keyboard when it is up).
                // The slot is the screen's shape (SessionControls.slotHeight) but never more than the height left
                // once the controls are measured: weight(fill = false) caps it at what remains, so with the keyboard
                // up the picture shrinks (letterboxed by RipGeometry.box, touch mapped through the same box) and the
                // controls are never covered. rc4's aspectRatio() measured past its constraints (owner screenshots
                // 06-08); rc6's weight(1f) gave the terminal all the height and left a black band (screenshots 08-12).
                val slotHold = remember(boxWidth) { SessionControls.SlotHold() }
                val slot = slotHold.hold(SessionControls.slotHeight(boxWidth.value, screen, frame?.cols ?: Ansi.W, frame?.rows ?: Ansi.H)).dp
                // 1.0: all the controls sit together at the bottom, right above the keyboard when it is up, and spare
                // height is the black of the terminal.
                val arrangement = remember { StackArrangement(anchored = 1, keyboardShown = true) }
                Column(Modifier.fillMaxSize().background(Color.Black), verticalArrangement = arrangement) {
                    terminal(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = slot))
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).testTag(SESSION_PANEL_TAG)) {
                        if (toolsOpen) toolsPanel()
                        if (panel == SessionControls.Panel.ONE_ROW) oneRowBar() else { sessionBar(); keyStrip() }
                        composer()
                    }
                }
            }
        }
    }

    ReportMaskedEntry(vm, maskedOpen)
    SessionExtraDialogs(vm, extras, board, atPasswordPrompt)
    if (maskedOpen) {
        MaskedEntryDialog(
            title = "Hidden entry",
            label = "Password",
            explanation = "Sent to the BBS as typed, then forgotten: not shown, not kept in history, not saved.",
            onSend = { text, enter ->
                maskedOpen = false
                vm.sendMasked(MaskedSend.payload(text, enter))
            },
            onCancel = { maskedOpen = false },
        )
    }
    if (askDisconnect) {
        // The connection may end while the question is up (network loss): then there is nothing left to confirm.
        LaunchedEffect(status) { if (!SessionControls.confirmsDisconnect(status)) askDisconnect = false }
        DisconnectDialog(
            target = status.removePrefix("Connected · ").ifBlank { "this BBS" },
            onConfirm = { askDisconnect = false; vm.disconnect() },
            onStay = { askDisconnect = false },
        )
    }
    if (scrollbackOpen) ScrollbackDialog(load = vm::scrollback, onClose = { scrollbackOpen = false }, cols = frame?.cols ?: Ansi.W)
    paste?.let { r ->
        PasteDialog(r, hidden = atPasswordPrompt, onSend = { paste = null; if (atPasswordPrompt) vm.sendMasked(r.text) else vm.sendRaw(r.text) }, onCancel = { paste = null })
    }
    if (pasteEmpty) {
        AlertDialog(
            onDismissRequest = { pasteEmpty = false },
            text = { Text(PasteText.EMPTY) },
            confirmButton = { TextButton(onClick = { pasteEmpty = false }) { Text("Close") } },
        )
    }
    if (statusOpen) StatusDialog(statusText, onClose = { statusOpen = false })
}

/**
 * The status line: error colour for a failure, and announced to TalkBack when it changes. A tap opens the whole text
 * in a dialog (rc7), so nothing is ever only "...".
 */
@Composable
private fun StatusLine(text: String, kind: StatusKind, full: Boolean = false, short: String? = null, onOpen: () -> Unit = {}) {
    // [short]: what the narrow session bar shows. The full text stays what TalkBack reads.
    val compact = short != null
    Text(
        short ?: text,
        style = MaterialTheme.typography.bodySmall,
        color = if (kind == StatusKind.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
        // rc6: a failure is shown whole (owner screenshot 04 cut "the host name could not be ..." short).
        maxLines = if (full) Int.MAX_VALUE else if (compact) 1 else 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .testTag(STATUS_TAG)
            .clickable(onClickLabel = "Show the whole status", onClick = onOpen)
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .then(if (compact) Modifier.wrapContentHeight(Alignment.CenterVertically) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .then(
                if (short != null && short != text) {
                    Modifier.clearAndSetSemantics {
                        this.text = AnnotatedString(text)
                        liveRegion = LiveRegionMode.Polite
                    }
                } else {
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                },
            ),
    )
}

@Composable
private fun StatusDialog(text: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Connection status") },
        text = { Text(text, modifier = Modifier.testTag(STATUS_FULL_TAG).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** Shows what Paste is about to send. At a password prompt the text stays hidden, like everything typed there. */
@Composable
private fun PasteDialog(r: PasteText.Ready, hidden: Boolean, onSend: () -> Unit, onCancel: () -> Unit) {
    if (hidden) SecureWindow()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(PasteText.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.lines > 1) Text(PasteText.LINES_NOTE)
                if (r.cut) Text(PasteText.CUT_NOTE)
                Text(
                    if (hidden) PasteText.hidden(r) else PasteText.preview(r),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(PASTE_PREVIEW_TAG),
                )
            }
        },
        confirmButton = { TextButton(onClick = onSend) { Text(PasteText.SEND) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(PasteText.CANCEL) } },
    )
}

@Composable
private fun DisconnectDialog(target: String, onConfirm: () -> Unit, onStay: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("Disconnect?") },
        text = { Text("End the session with $target? You will need to log in again to come back.") },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag(DISCONNECT_CONFIRM_TAG),
            ) { Text("Disconnect") }
        },
        dismissButton = {
            TextButton(onClick = onStay, modifier = Modifier.testTag(DISCONNECT_STAY_TAG)) { Text("Stay connected") }
        },
    )
}

/** The portrait column's placement rule (SessionControls.stack) as a Compose arrangement. */
private class StackArrangement(private val anchored: Int, private val keyboardShown: Boolean) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) =
        SessionControls.stack(totalSize, sizes, anchored, keyboardShown, outPositions)
}

/**
 * One key of the key bar. The label shrinks to fit its cell (down to SessionControls.keyLabelMinSp) instead of being cut, so a large font
 * scale or a narrow phone never shows half a word. [selected] fills the key and makes the label bold, for the Ctrl
 * latch and the Fn toggle (state is never shown by colour alone). The touch target stays at least 48 dp tall.
 */
@Composable
private fun KeyCell(label: String, onClick: () -> Unit, modifier: Modifier, selected: Boolean = false) {
    val colors = if (selected) {
        ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    } else {
        ButtonDefaults.textButtonColors()
    }
    TextButton(
        onClick = onClick,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        val style = MaterialTheme.typography.labelLarge.copy(
            color = LocalContentColor.current,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
        BasicText(
            text = label,
            style = style,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(
                minFontSize = SessionControls.keyLabelMinSp(LocalDensity.current.fontScale).sp,
                maxFontSize = style.fontSize,
                stepSize = 0.5.sp,
            ),
        )
    }
}

@Composable
private fun Button(onClick: () -> Unit, label: String) {
    androidx.compose.material3.Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
}

/** Where the text cursor is in unzoomed view pixels, or null when no text shows it. No width: only its row counts. */
private fun cursorBand(f: TerminalFrame?, w: Float, h: Float, screen: ScreenMode, gapPx: Float): Rect? {
    if (f == null || f.cursorRow !in 0 until f.rows) return null
    fun inGrid(top: Float): Rect {
        val (cw, ch) = Viewport.cell(w, h - top, f.cols, f.rows)
        val x = (w - cw * f.cols) / 2 + f.cursorCol * cw
        return Rect(x, top + f.cursorRow * ch, x + cw, top + (f.cursorRow + 1) * ch)
    }
    return when (screen) {
        ScreenMode.TEXT -> inGrid(0f)
        ScreenMode.SPLIT -> {
            if (!ScreenLayout.pictureSplit(screen, w, h)) return null
            inGrid(ripRect(w, h, true).bottom + gapPx)
        }
        ScreenMode.PICTURE -> {
            val win = f.textWindow ?: return null
            val d = ripRect(w, h, false)
            val sy = d.height / 350f
            Rect(0f, d.top + win.y0 * sy, 0f, d.top + (win.y1 + 1) * sy)
        }
    }
}

@Composable
private fun TerminalArea(
    frame: TerminalFrame?,
    screen: ScreenMode,
    zoom: Zoom,
    onZoom: (Zoom) -> Unit,
    followCursor: Boolean,
    onTap: (Int, Int) -> Unit,
    onKey: (String) -> Unit,
    modifier: Modifier,
) {
    val paint = rememberTerminalPaint()
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val gapPx = with(LocalDensity.current) { 4.dp.toPx() }
    val latestZoom by androidx.compose.runtime.rememberUpdatedState(zoom)
    // 0.9.0 fix: read at tap time. Keying the tap detector on these restarted it on every frame from the BBS and
    // cancelled a tap in progress (TouchWhileStreamingDeviceTest).
    val latestFrame by androidx.compose.runtime.rememberUpdatedState(frame)
    val latestScreen by androidx.compose.runtime.rememberUpdatedState(screen)
    val latestOnTap by androidx.compose.runtime.rememberUpdatedState(onTap)
    // Keep the zoom inside the view after a size change, and the cursor line in view while zoomed and typing.
    LaunchedEffect(viewSize, frame?.cursorRow, frame?.cursorCol, followCursor, zoom.zoomed, screen) {
        val w = viewSize.width.toFloat()
        val h = viewSize.height.toFloat()
        var z = Viewport.resized(latestZoom, w, h)
        if (followCursor) cursorBand(frame, w, h, screen, gapPx)?.let { c ->
            z = Viewport.follow(z, c.top, c.bottom, w, h, c.left, c.right)
        }
        if (z != latestZoom) onZoom(z)
    }
    val description = remember(frame) { "BBS terminal. " + (frame?.let { TerminalKeys.screenText(it.chars, it.cols, it.ext) } ?: "") }
    Box(
        modifier = modifier
            .background(Color.Black)
            .onSizeChanged { viewSize = it }
            .focusable()
            .semantics { contentDescription = description }
            .testTag(TERMINAL_TAG)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val text = keyText(e) ?: return@onKeyEvent false
                onKey(text)
                true
            }
            .pointerInput(Unit) {
                // Two-finger pinch zooms (1x to 4x) about the fingers; once zoomed, a drag pans.
                detectTransformGestures { centroid, pan, factor, _ ->
                    val z = latestZoom
                    if (factor != 1f || z.zoomed) {
                        onZoom(Viewport.transform(z, centroid.x, centroid.y, factor, pan.x, pan.y, size.width.toFloat(), size.height.toFloat()))
                    }
                }
            }
            .pointerInput(Unit) {
                // A tap and a long press both click the RIP region under the finger. detectTapGestures does not
                // call onTap for a press held past the long-press timeout, so without onLongPress a slow tap was lost.
                // The release must be within the touch slop of the press: a swipe that ends on a region is not a click.
                // No RIP region needs a drag, so a drag sends nothing. A zoomed view maps the touch back first, and
                // the picture box comes from the same ScreenLayout rule the drawing below uses, read at tap time
                // from the current size, so the mapping follows every viewport change.
                fun click(offset: Offset) {
                    val screen = latestScreen
                    val shown = latestFrame
                    if (shown == null || screen == ScreenMode.TEXT) return
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val (cx, cy) = Viewport.toContent(latestZoom, offset.x, offset.y)
                    RipGeometry.viewToFrameIn(cx, cy, w, h, ScreenLayout.pictureSplit(screen, w, h), shown.bitmap?.height ?: RipGeometry.FRAME_H)
                        ?.let { (fx, fy) -> latestOnTap(fx, fy) }
                }
                var down = Offset.Zero
                val slop = viewConfiguration.touchSlop
                fun clickIfStill(o: Offset) { if ((o - down).getDistance() <= slop) click(o) }
                detectTapGestures(onPress = { down = it }, onTap = ::clickIfStill, onLongPress = ::clickIfStill)
            },
    ) {
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.dx
                translationY = zoom.dy
                clip = true
            },
        ) {
            val f = frame ?: return@Canvas
            val w = size.width
            val h = size.height
            val bitmap = f.bitmap
            if (screen == ScreenMode.TEXT || bitmap == null) {
                drawAnsi(f, 0f, 0f, w, h, paint)
                return@Canvas
            }
            val split = ScreenLayout.pictureSplit(screen, w, h)
            val d = ripRect(w, h, split)
            drawImage(
                image = bitmap.asImageBitmap(),
                dstOffset = IntOffset(d.left.roundToInt(), d.top.roundToInt()),
                dstSize = IntSize(d.width.roundToInt(), d.height.roundToInt()),
                filterQuality = FilterQuality.None,
            )
            if (split) {
                val top = d.bottom + 4.dp.toPx()
                drawAnsi(f, 0f, top, w, h - top, paint)
            } else {
                f.textWindow?.let { drawTextWindow(f, it, d, paint) }
            }
        }
    }
}

/**
 * The text grid's latest lines, drawn inside the RIP text window on the picture, as a RIP terminal shows its TTY text
 * window on the graphics screen (RIPscrip 1.54 RIP_TEXT_WINDOW). The window shows the last [RipTextWindow.Window.rows]
 * lines up to the cursor line, and its first [RipTextWindow.Window.cols] columns.
 */
private fun DrawScope.drawTextWindow(f: TerminalFrame, win: RipTextWindow.Window, d: Rect, paint: Paint) {
    val sx = d.width / 640f
    val sy = d.height / 350f
    val left = d.left + win.x0 * sx
    val top = d.top + win.y0 * sy
    val cols = win.cols.coerceIn(1, f.cols)
    val rows = win.rows.coerceIn(1, f.rows)
    val cw = (win.x1 - win.x0 + 1) * sx / cols
    val ch = (win.y1 - win.y0 + 1) * sy / rows
    val last = if (f.cursorRow in 0 until f.rows) f.cursorRow else f.rows - 1
    val first = (last - rows + 1).coerceAtLeast(0)
    drawGrid(f, left, top, cw, ch, first, last - first + 1, cols, paint)
}

/**
 * The text grid, fitted to the area: full width, cells up to the EGA 8x14-on-4:3 shape (Viewport.cell). The cursor is
 * a line under its cell, unless the board hid it.
 */
private fun DrawScope.drawAnsi(f: TerminalFrame, left: Float, top: Float, w: Float, h: Float, paint: Paint) {
    if (h <= 0f) return
    val (cw, ch) = Viewport.cell(w, h, f.cols, f.rows)
    if (cw <= 0f) return
    val x0 = left + (w - cw * f.cols) / 2
    drawGrid(f, x0, top, cw, ch, 0, f.rows, f.cols, paint)
    if (f.cursorVisible && f.cursorRow in 0 until f.rows && f.cursorCol in 0 until f.cols) {
        val line = ch * 0.12f
        drawRect(
            color = Color(Ansi.COLORS[7]),
            topLeft = Offset(x0 + f.cursorCol * cw, top + (f.cursorRow + 1) * ch - line),
            size = Size(cw, line),
        )
    }
}

/** Rows [firstRow] .. [firstRow]+[rowCount]-1 and the first [colCount] columns of the grid, in cells of [cw] x [ch]. */
private fun DrawScope.drawGrid(
    f: TerminalFrame,
    x0: Float,
    top: Float,
    cw: Float,
    ch: Float,
    firstRow: Int,
    rowCount: Int,
    colCount: Int,
    paint: Paint,
) {
    if (cw <= 0f || ch <= 0f) return
    paint.textSize = ch * 0.8f
    paint.textScaleX = 1f
    val advance = paint.measureText("M")
    // Taller cells than the font's own shape: narrow the glyphs to the cell instead of letting them overlap.
    val narrow = if (advance > 0f) min(1.4f, cw * 0.98f / advance) else 1f
    // Double-width characters come from other fonts, about as wide as they are high; emoji a little wider.
    val wideAdvance by lazy(LazyThreadSafetyMode.NONE) {
        paint.textScaleX = 1f
        maxOf(paint.measureText("\u6f22"), paint.measureText("\ud83d\ude00"))
    }
    val cols = colCount.coerceAtMost(f.cols)
    for (r in 0 until rowCount) {
        val y = firstRow + r
        if (y !in 0 until f.rows) continue
        val yy = top + r * ch
        // Backgrounds first, one rectangle per stretch of colour: a larger grid has over 6,000 cells, and a
        // double-width character must not be covered by the background of its second cell.
        var x = 0
        while (x < cols) {
            val from = x
            val colour = f.bg[y * f.cols + x]
            while (x < cols && f.bg[y * f.cols + x] == colour) x++
            drawRect(
                color = Color(Ansi.argb(colour)),
                topLeft = Offset(x0 + from * cw, yy),
                size = Size((x - from) * cw + 0.2f, ch + 0.2f),
            )
        }
        for (c in 0 until cols) {
            val i = y * f.cols + c
            if (f.chars[i] == ' ' && f.ext?.get(i) == null || f.chars[i] == Cells.TAIL) continue
            val wide = c + 1 < f.cols && f.chars[i + 1] == Cells.TAIL
            paint.textScaleX = if (wide && wideAdvance > 0f) min(1.4f, 2 * cw * 0.98f / wideAdvance) else narrow
            paint.color = Ansi.argb(f.fg[i])
            val xx = x0 + c * cw
            val text = f.ext?.get(i)
            if (text != null) {
                drawContext.canvas.nativeCanvas.drawText(text, xx, yy + ch * 0.78f, paint)
            } else {
                drawTerminalChar(drawContext.canvas.nativeCanvas, f.chars, i, xx, yy, cw, ch, paint)
            }
        }
    }
}
