package com.barelybooting.rip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Height of the session bar and of the key strip under it. */
internal val BAR_HEIGHT = 48.dp

/** One key of the strip that scrolls sideways: text or an icon, touchable over its whole cell. */
@Composable
internal fun StripKey(
    label: String?,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    val ink = if (selected) c.onPrimary else c.onSurface
    Row(
        modifier.height(BAR_HEIGHT).widthIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp).clip(CAP).background(if (selected) c.primary else Color.Transparent)
            .padding(horizontal = if (label != null && label.length > 2) 9.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        if (label != null) {
            Text(label, color = ink, maxLines = 1, softWrap = false, style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

/** A square button beside the session name. */
@Composable
internal fun BarButton(icon: ImageVector, onClick: () -> Unit, modifier: Modifier, selected: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Box(modifier.size(BAR_HEIGHT).clickable(role = Role.Button, onClick = onClick).padding(4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().clip(CAP).background(if (selected) c.primary else c.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (selected) c.onPrimary else c.onSurface, modifier = Modifier.size(22.dp))
        }
    }
}

internal val CAP = RoundedCornerShape(10.dp)

/** Shrinks to fit its cell instead of being cut, down to SessionControls.keyLabelMinSp. */
@Composable
private fun FitLabel(text: String, style: TextStyle, color: Color, bold: Boolean) {
    BasicText(
        text = text,
        style = style.copy(color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(
            minFontSize = SessionControls.keyLabelMinSp(LocalDensity.current.fontScale).sp,
            maxFontSize = style.fontSize,
            stepSize = 0.5.sp,
        ),
    )
}

/** One tool of the panel: an icon with its name under it. */
@Composable
internal fun ToolCell(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val c = MaterialTheme.colorScheme
    val ink = when {
        selected -> c.onPrimary
        enabled -> c.primary
        else -> c.onSurface.copy(alpha = 0.38f)
    }
    Column(
        modifier.height(56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(2.dp)
            .clip(CAP).background(if (selected) c.primary else c.surfaceContainerHighest).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp).align(Alignment.CenterHorizontally))
        FitLabel(label, MaterialTheme.typography.labelMedium, ink, selected)
    }
}

/** RIPley's own line icons, drawn on a 24 x 24 grid. */
internal object ToolIcons {
    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    val Keyboard by lazy { icon("keyboard", "M3 6H21V18H3Z M7 10H7.01 M11 10H11.01 M15 10H15.01 M18 10H18.01 M8 14.5H16") }
    val Password by lazy { icon("password", "M6 11H18V20H6Z M8.5 11V8A3.5 3.5 0 0 1 15.5 8V11 M12 14.5V16.5") }
    val Paste by lazy { icon("paste", "M9 5H6V21H18V5H15 M9 3.5H15V7H9Z M9 12H15 M9 16H13") }
    val Scrollback by lazy { icon("scrollback", "M4 7H12 M4 12H12 M4 17H20 M17 13V4 M14 7L17 4L20 7") }
    val Transfer by lazy { icon("transfer", "M8 20V4 M4.5 7.5L8 4L11.5 7.5 M16 4V20 M12.5 16.5L16 20L19.5 16.5") }
    /** The arrow keys, drawn larger than the font's arrows. Null for every other key. */
    fun arrow(label: String): ImageVector? = when (label) {
        "←" -> Left
        "→" -> Right
        "↑" -> Up
        "↓" -> Down
        else -> null
    }

    private val Left by lazy { icon("left", "M20 12H4 M10.5 5.5L4 12L10.5 18.5") }
    private val Right by lazy { icon("right", "M4 12H20 M13.5 5.5L20 12L13.5 18.5") }
    private val Up by lazy { icon("up", "M12 20V4 M5.5 10.5L12 4L18.5 10.5") }
    private val Down by lazy { icon("down", "M12 4V20 M5.5 13.5L12 20L18.5 13.5") }
    val Close by lazy { icon("close", "M6 6L18 18 M18 6L6 18") }
    val Save by lazy { icon("save", "M12 3V14 M7.5 10L12 14.5L16.5 10 M4 17V21H20V17") }
    val Quick by lazy { icon("quick", "M13 3L5 13.5H11.5L10.5 21L19 10H12.5Z") }
    val Report by lazy { icon("report", "M6 21V4H18L15.5 8.5L18 13H6") }
    val More by lazy { icon("more", "M4 5H10V11H4Z M14 5H20V11H14Z M4 15H10V21H4Z M14 15H20V21H14Z") }
}
