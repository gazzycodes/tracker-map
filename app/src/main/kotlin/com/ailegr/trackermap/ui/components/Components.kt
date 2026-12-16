package com.ailegr.trackermap.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

/** Real app icons on the phone; a letter in a circle in previews. Supplied by the activity. */
val LocalAppIcon = staticCompositionLocalOf<(String) -> ImageBitmap?> { { null } }

private val cardShape = RoundedCornerShape(22.dp)

/** A frosted-glass panel: faint fill, hairline edge with a light top glint. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val edge = Brush.verticalGradient(listOf((accent ?: Palette.Cyan).copy(alpha = 0.35f), Palette.Edge.copy(alpha = 0.08f)))
    Column(
        modifier
            .clip(cardShape)
            .background(Brush.verticalGradient(listOf(Palette.GlassStrong, Palette.Glass)))
            .border(1.dp, edge, cardShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.Label, modifier = modifier.padding(top = 20.dp, bottom = 8.dp))
}

/** A number that eases to its new value, with a small caption under it. */
@Composable
fun Stat(value: Long, label: String, modifier: Modifier = Modifier, color: Color = Palette.Text, format: (Long) -> String = { it.toString() }) {
    val shown by animateFloatAsState(value.toFloat(), tween(280), label = "stat")
    Column(modifier) {
        Text(format(shown.toLong()), style = Type.Number.copy(color = color, fontSize = 24.sp), maxLines = 1)
        Text(label, style = Type.Label.copy(letterSpacing = 0.4.sp, fontSize = 11.sp), maxLines = 1)
    }
}

@Composable
fun AppIcon(pkg: String?, label: String, size: Dp = 36.dp) {
    val icon = pkg?.let { LocalAppIcon.current(it) }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4)))
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Palette.GlassStrong).border(1.dp, Palette.Edge, RoundedCornerShape(size / 4)),
            contentAlignment = Alignment.Center,
        ) {
            Text(label.take(1).uppercase(), color = Palette.Cyan, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.42f).sp)
        }
    }
}

@Composable
fun GradeBadge(grade: String, size: Dp = 30.dp) {
    val c = Palette.grade(grade)
    Box(Modifier.size(size).clip(CircleShape).background(c.copy(alpha = 0.12f)).border(1.dp, c.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
        Text(grade, color = c, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp, style = Type.Mono)
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

/** A tiny line chart of the last 24 hours, glowing in the app's tone. */
@Composable
fun Sparkline(values: List<Long>, modifier: Modifier = Modifier, color: Color = Palette.Cyan) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
        val step = size.width / (values.size - 1)
        val p = Path()
        values.forEachIndexed { i, v ->
            val x = i * step
            val y = size.height - (v / max) * (size.height - 2f) - 1f
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        val fill = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent)))
        drawPath(p, color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Palette.Text else Palette.Faint, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Cyan, checkedThumbColor = Palette.Void, uncheckedTrackColor = Palette.Glass),
        )
    }
}

/** Small pill used for sort choices and quick picks. */
@Composable
fun Pill(text: String, selected: Boolean, color: Color = Palette.Cyan, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) color.copy(alpha = 0.16f) else Palette.Glass)
            .border(1.dp, if (selected) color.copy(alpha = 0.7f) else Palette.Edge, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(text, color = if (selected) color else Palette.Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

/** A flat action button with a coloured outline. */
@Composable
fun ActionButton(text: String, color: Color = Palette.Cyan, filled: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // A light tick under the finger and a small press-in, so every button answers the touch.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.96f else 1f, label = "press")
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (filled) color else color.copy(alpha = if (pressed) 0.22f else 0.10f))
            .border(1.dp, color.copy(alpha = if (filled) 1f else 0.5f), RoundedCornerShape(14.dp))
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.Button) {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) Palette.Void else color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        // The value is measured first and keeps its full width; a long label wraps instead of cutting the number short.
        Text(key, color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(value, color = valueColor, style = Type.Mono.copy(fontSize = 13.sp, color = valueColor), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(top = 18.dp, bottom = 6.dp)) {
        Text(title, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = Palette.Text, letterSpacing = (-0.5).sp)
        if (subtitle != null) Text(subtitle, color = Palette.Muted, fontSize = 14.sp)
    }
}

@Composable
fun EmptyNote(text: String) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text(text, color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

/** A thin glowing ring that fills toward a goal. */
@Composable
fun Ring(fraction: Float, modifier: Modifier = Modifier, color: Color = Palette.Cyan, width: Dp = 10.dp) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(280), label = "ring")
    Canvas(modifier) {
        val w = width.toPx()
        val r = size.minDimension / 2 - w
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Palette.Glass, r, c, style = Stroke(w))
        val over = fraction > 1f
        val sweep = 360f * f
        val brush = Brush.sweepGradient(listOf(color.copy(alpha = 0.3f), if (over) Palette.Magenta else color, color.copy(alpha = 0.3f)), c)
        drawArc(brush, -90f, sweep, false, topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(w, cap = StrokeCap.Round))
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** A plain yes-or-cancel question before a step that can break things. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Deep,
        title = { Text(title, color = Palette.Text, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
        text = { Text(body, color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = { ActionButton(confirm, Palette.Magenta) { onConfirm() } },
        dismissButton = { ActionButton("Cancel", Palette.Muted) { onDismiss() } },
    )
}
