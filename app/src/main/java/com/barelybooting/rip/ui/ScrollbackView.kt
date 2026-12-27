package com.barelybooting.rip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.Cells
import com.barelybooting.rip.protocol.ScrollbackCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

const val SCROLLBACK_BUTTON_TAG = "scrollback-button"
const val SCROLLBACK_VIEW_TAG = "scrollback-view"

/** Words of the scrollback view, for the device tests and the user guide. */
object ScrollbackWords {
    const val BUTTON = "Scrollback"
    const val HINT = "Press and hold to select text, then Copy."
    const val EMPTY = "Nothing here yet. Lines show up as the BBS sends them."
    const val LARGER = "Larger text"
    const val FIT = "Fit width"
    const val CLOSE = "Close"
}

/** Builds the coloured text. Pure, so the JVM tests can check it (ScrollbackRenderTest). */
internal object ScrollbackRender {
    /** Lines in one text block. Several blocks keep each text layout small. */
    const val BLOCK = 50

    /** Line [r] up to its last cell that shows something: a character, or a coloured background. */
    fun width(h: ScrollbackCopy, r: Int): Int {
        for (x in h.cols - 1 downTo 0) {
            val i = r * h.cols + x
            if (h.chars[i] != ' ' || h.bg[i] != 0) return x + 1
        }
        return 0
    }

    /** Lines [from] until [to], one style run per stretch of equal colours. */
    fun block(h: ScrollbackCopy, from: Int, to: Int): AnnotatedString = buildAnnotatedString {
        for (r in from until to) {
            if (r > from) append('\n')
            val end = r * h.cols + width(h, r)
            var i = r * h.cols
            while (i < end) {
                var j = i + 1
                while (j < end && h.fg[j] == h.fg[i] && h.bg[j] == h.bg[i]) j++
                val style = SpanStyle(
                    color = Color(Ansi.argb(h.fg[i])),
                    background = if (h.bg[i] == 0) Color.Unspecified else Color(Ansi.argb(h.bg[i])),
                )
                withStyle(style) { append(Cells.text(h.chars, h.ext, i, j)) }
                i = j
            }
        }
    }

    fun blocks(h: ScrollbackCopy): List<AnnotatedString> =
        (0 until h.lines step BLOCK).map { block(h, it, minOf(it + BLOCK, h.lines)) }
}

/**
 * The lines that scrolled away and the current screen, over the whole display, newest at the bottom. A still copy
 * taken when it opens: the session carries on underneath. Selecting and copying is Android's own text selection, so
 * the app puts nothing on the clipboard by itself; only what the user selects and copies gets there.
 */
@Composable
internal fun ScrollbackDialog(load: () -> ScrollbackCopy?, onClose: () -> Unit, cols: Int = Ansi.W) {
    // The copy waits for the terminal engine's lock, so it is taken off the main thread.
    val blocks by produceState<List<AnnotatedString>?>(null) {
        value = withContext(Dispatchers.Default) { load()?.let(ScrollbackRender::blocks).orEmpty() }
    }
    var larger by remember { mutableStateOf(false) }
    val down = rememberScrollState()
    var keep by remember { mutableFloatStateOf(1f) }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // A dialog has its own window, whose status bar icons are white by default: dark ones on a light surface.
        val view = LocalView.current
        val lightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = lightSurface
                    isAppearanceLightNavigationBars = lightSurface
                }
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ScrollbackWords.BUTTON,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TextButton(
                        onClick = {
                            keep = if (down.maxValue in 1 until Int.MAX_VALUE) down.value / down.maxValue.toFloat() else 1f
                            larger = !larger
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(if (larger) ScrollbackWords.FIT else ScrollbackWords.LARGER)
                    }
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(ScrollbackWords.CLOSE) }
                }
                Text(
                    if (blocks?.isEmpty() == true) ScrollbackWords.EMPTY else ScrollbackWords.HINT,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                    val density = LocalDensity.current
                    val measurer = rememberTextMeasurer()
                    // The text size at which [cols] columns fill the width, from this font's own advance.
                    val advance = remember(measurer, density, cols) {
                        measurer.measure("M".repeat(cols), TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp)).size.width
                    }
                    val fit = 20f * constraints.maxWidth / advance.coerceAtLeast(1) * 0.99f
                    val size = if (larger) maxOf(fit * 1.8f, 12f) else fit
                    val style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = size.sp,
                        lineHeight = (size * 1.25f).sp,
                        color = Color(Ansi.COLORS[7]),
                        // Columns start at the left whatever script a line begins with.
                        textDirection = TextDirection.Ltr,
                    )
                    val across = rememberScrollState()
                    // Opens at the newest line, and keeps its place when the text size changes: the wanted position is
                    // a share of the whole, applied each time the text has been laid out at a new height.
                    var laidOut by remember { mutableIntStateOf(0) }
                    LaunchedEffect(down.maxValue, blocks) {
                        val max = down.maxValue
                        if (blocks.isNullOrEmpty() || max !in 1 until Int.MAX_VALUE) return@LaunchedEffect
                        val share = if (laidOut == 0) 1f else keep
                        laidOut = max
                        down.scrollTo((share * max).roundToInt())
                    }
                    SelectionContainer(Modifier.fillMaxSize().testTag(SCROLLBACK_VIEW_TAG)) {
                        Column(Modifier.fillMaxSize().verticalScroll(down).horizontalScroll(across, enabled = larger)) {
                            blocks.orEmpty().forEach { BasicText(it, style = style, softWrap = false) }
                        }
                    }
                }
            }
        }
    }
}
