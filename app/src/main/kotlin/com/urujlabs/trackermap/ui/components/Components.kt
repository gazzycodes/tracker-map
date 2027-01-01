package com.urujlabs.trackermap.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type

/** Real app icons on the phone; a letter in a circle in previews. Supplied by the activity. */
val LocalAppIcon = staticCompositionLocalOf<(String) -> ImageBitmap?> { { null } }

private val cardShape = RoundedCornerShape(22.dp)

/**
 * A panel with a hairline edge. With [onClick] it opens something: its edge is lit and it ends in the arrow. Without, the
 * edge stays quiet so it doesn't pass for a button.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    does: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lit = (accent ?: Palette.Cyan).copy(alpha = if (onClick != null) 0.55f else if (accent != null) 0.35f else 0.14f)
    val edge = if (Palette.isLight && onClick == null && accent == null) Brush.verticalGradient(listOf(Palette.Edge, Palette.Edge))
        else Brush.verticalGradient(listOf(lit, if (onClick != null) lit.copy(alpha = 0.25f) else Palette.Edge.copy(alpha = if (Palette.isLight) 1f else 0.08f)))
    val panel = modifier
        .then(if (onClick != null) Modifier.tap(does, corner = 22.dp, onClick = onClick) else Modifier)
        .clip(cardShape)
        .background(Brush.verticalGradient(listOf(Palette.GlassStrong, Palette.Glass)))
        .border(1.dp, edge, cardShape)
        .padding(padding)
    if (onClick == null) Column(panel, content = content)
    else Row(panel, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), content = content)
        Spacer(Modifier.width(10.dp))
        Chevron(accent ?: Palette.Cyan)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.Label, modifier = modifier.padding(top = 20.dp, bottom = 8.dp))
}

/** The caption under a number: "1 country", not "1 countries". */
internal fun caption(value: Long, many: String): String =
    if (value != 1L) many else when (many) { "connections" -> "connection"; "companies" -> "company"; "countries" -> "country"; else -> many }

/** A number that eases to its new value, with a small caption under it. */
@Composable
fun Stat(value: Long, label: String, modifier: Modifier = Modifier, color: Color = Palette.Text, format: (Long) -> String = { Format.count(it) }) {
    val shown by animateFloatAsState(value.toFloat(), tween(280), label = "stat")
    Column(modifier) {
        // The exact number once it has settled: a Float can't hold every digit of a very big one.
        FitText(format(if (shown == value.toFloat()) value else shown.toLong()), Type.Number.copy(color = color, fontSize = 24.sp), smallest = 10f)
        FitText(caption(value, label), Type.Label.copy(letterSpacing = 0.4.sp), smallest = 8f)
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
            Text(label.take(1).uppercase(), color = Palette.Cyan, fontWeight = FontWeight.SemiBold, fontSize = (size * 0.42f).fixedSp, lineHeight = (size * 0.5f).fixedSp)
        }
    }
}

@Composable
fun GradeBadge(grade: String, size: Dp = 30.dp) {
    val c = Palette.grade(grade)
    Box(Modifier.size(size).clip(CircleShape).background(c.copy(alpha = 0.12f)).border(1.dp, c.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
        Text(grade, color = c, fontWeight = FontWeight.Bold, fontSize = (size * 0.45f).fixedSp, lineHeight = (size * 0.55f).fixedSp, style = Type.Mono)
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
        // The whole row is the switch, and a screen reader hears it once, as one.
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Palette.Text else Palette.Faint, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Palette.Cyan, checkedThumbColor = Palette.OnAccent, uncheckedTrackColor = Palette.Glass,
                uncheckedThumbColor = Palette.Muted, uncheckedBorderColor = Palette.Muted,
            ),
        )
    }
}

/** One of a set of choices; the picked one is filled. */
@Composable
fun Pill(text: String, selected: Boolean, color: Color = Palette.Cyan, onClick: () -> Unit) {
    val fill by androidx.compose.animation.animateColorAsState(if (selected) color.copy(alpha = 0.20f) else Palette.Glass, tween(160), label = "pill")
    Box(
        Modifier.tap(null, corner = 50.dp, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .background(fill)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) color else Palette.Muted.copy(alpha = 0.45f), RoundedCornerShape(50))
            .defaultMinSize(minHeight = 38.dp).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) color else Palette.Text.copy(alpha = 0.85f), fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

/** The main kind of button: a coloured outline, or filled for the one step a screen is about. */
@Composable
fun ActionButton(text: String, color: Color = Palette.Cyan, filled: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.tap(null, corner = 14.dp, onClick = onClick)
            .background(if (filled) color else color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = if (filled) 1f else 0.55f), RoundedCornerShape(14.dp))
            .defaultMinSize(minHeight = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) Palette.OnAccent else words(color), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** The words on a button: a grey button is a quieter choice, not one that is switched off, so its words stay bright. */
internal fun words(c: Color): Color = if (c == Palette.Muted) Palette.Text else c

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Palette.Text) {
    // A value that doesn't fit beside its name goes under it, so neither is ever cut or squeezed.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(end = 12.dp))
        Text(value, style = Type.Mono.copy(fontSize = 13.sp, lineHeight = 18.sp, color = valueColor))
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
        drawCircle(Palette.Faint.copy(alpha = 0.45f), r, c, style = Stroke(w))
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
