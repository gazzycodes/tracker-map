package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.Dot
import com.urujlabs.trackermap.ui.components.GlassCard
import androidx.compose.ui.platform.LocalDensity
import com.urujlabs.trackermap.ui.components.LocalRoomy
import com.urujlabs.trackermap.ui.components.Stat
import com.urujlabs.trackermap.ui.components.drawIn
import com.urujlabs.trackermap.ui.model.HistoryBarUi
import com.urujlabs.trackermap.ui.model.HistoryUi
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type

/** Pulse's numbers for a week, a month, a year or everything so far, with a bar for each day (or run of days). */
@Composable
fun HistoryCard(h: HistoryUi) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text(h.range.ifEmpty { "Adding it up…" }, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        h.since?.let { Text(it, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp) }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.alpha(if (h.loading) 0.45f else 1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val stats = listOf<@Composable (Modifier) -> Unit>(
                { Stat(h.connections, "connections", it) },
                { Stat(h.trackers, "to trackers", it, Palette.Amber) },
                { Stat(h.blocked, "blocked", it) },
                { Stat(h.companies.toLong(), "companies", it) },
                { Stat(h.countries.toLong(), "countries", it) },
                { Stat(h.bytes, "data used", it) { b -> Format.bytes(b) } },
            )
            for (line in stats.chunked(if (LocalRoomy.current) 3 else 2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (stat in line) stat(Modifier.weight(1f)) }
            }
            if (h.mobileBytes > 0) Text("${Format.bytes(h.mobileBytes)} of it on mobile data", style = Type.Mono)
        }
        if (h.bars.any { it.recorded }) {
            Spacer(Modifier.size(16.dp))
            Chart(h)
        }
    }
}

@Composable
private fun Chart(h: HistoryUi) {
    // The newest bar is picked until another is tapped, so the line of figures under the chart is never empty.
    var picked by remember(h.period) { mutableStateOf<Int?>(null) }
    val at = (picked ?: h.bars.lastIndex).coerceIn(0, h.bars.lastIndex)
    val grow = drawIn(h.period)
    val measurer = rememberTextMeasurer()
    val most = h.bars.maxOf { it.connections }.coerceAtLeast(1)
    val small = Type.Label.copy(letterSpacing = 0.sp, fontSize = 10.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(Palette.Amber); Spacer(Modifier.width(5.dp)); Text("to trackers", style = small.copy(fontSize = 11.sp))
        Spacer(Modifier.width(14.dp))
        Dot(Palette.Chart); Spacer(Modifier.width(5.dp)); Text("other connections", style = small.copy(fontSize = 11.sp))
    }
    Spacer(Modifier.size(6.dp))
    Canvas(
        Modifier.fillMaxWidth().height(94.dp + with(LocalDensity.current) { 34.sp.toDp() })
            .pointerInput(h.period, h.bars.size) { detectTapGestures { p -> picked = (p.x / (size.width / h.bars.size)).toInt().coerceIn(0, h.bars.lastIndex) } }
            .semantics { contentDescription = "Connections: " + h.bars.filter { it.recorded }.joinToString("; ") { "${it.span}, ${it.connections}, ${it.trackers} to trackers" } },
    ) {
        val line = measurer.measure("0", small).size.height.toFloat()
        val labels = line + 5.dp.toPx()
        val top = line + 3.dp.toPx()
        val base = size.height - labels
        val room = base - top
        val slot = size.width / h.bars.size
        val w = minOf(slot - 2.dp.toPx(), 24.dp.toPx()).coerceAtLeast(2f)
        val gap = 2.dp.toPx()
        // One quiet line at the busiest bar's height with its number: enough to read the rest against.
        drawLine(Palette.Faint.copy(alpha = 0.6f), Offset(0f, top), Offset(size.width, top), 1f)
        drawText(measurer.measure(Format.count(most), small), topLeft = Offset(0f, 0f))
        drawLine(Palette.Faint, Offset(0f, base), Offset(size.width, base), 1f)
        // Labels are placed from the newest back, and one that would touch the last one placed is left out.
        var free = size.width
        for (i in h.bars.indices.reversed()) {
            if (h.bars[i].label.isEmpty()) continue
            val m = measurer.measure(h.bars[i].label, small, maxLines = 1, softWrap = false)
            val left = (i * slot + slot / 2 - m.size.width / 2).coerceIn(0f, (size.width - m.size.width).coerceAtLeast(0f))
            if (left + m.size.width > free) continue
            drawText(m, topLeft = Offset(left, size.height - m.size.height))
            free = left - 6.dp.toPx()
        }
        h.bars.forEachIndexed { i, b ->
            val x = i * slot + (slot - w) / 2
            val dim = if (i == at) 1f else 0.55f
            if (!b.recorded) {
                drawCircle(Palette.Faint, 1.5.dp.toPx(), Offset(x + w / 2, base - 5.dp.toPx()))
            } else if (b.connections > 0) {
                val full = (room * b.connections / most * grow).coerceAtLeast(2f)
                val part = if (b.trackers == 0L) 0f else (full * b.trackers / b.connections).coerceAtLeast(2f)
                val rest = full - part - if (part > 0) gap else 0f
                if (part > 0) bar(x, base - part, w, part, Palette.Amber.copy(alpha = dim), rounded = rest <= 0)
                if (rest > 0) bar(x, base - full, w, rest, Palette.Chart.copy(alpha = dim), rounded = true)
            }
            if (i == at) drawLine(Palette.Text, Offset(x, base + 2.dp.toPx()), Offset(x + w, base + 2.dp.toPx()), 2.dp.toPx())
        }
    }
    Spacer(Modifier.size(8.dp))
    val b = h.bars[at]
    Text(b.span, color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Text(figures(b), color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp)
    if (h.bars.size > 1) Text("Tap a bar to see its ${if (h.bars.any { it.span.contains(" to ") }) "days" else "day"}.", style = small.copy(fontSize = 11.sp), modifier = Modifier.padding(top = 4.dp))
}

internal fun figures(b: HistoryBarUi): String =
    if (!b.recorded) "Before your history starts."
    else if (b.connections == 0L) "No connections recorded."
    else "${Format.count(b.connections)} connections · ${Format.count(b.trackers)} to trackers · ${Format.count(b.blocked)} blocked · ${Format.bytes(b.bytes)}"

private fun androidx.compose.ui.graphics.drawscope.DrawScope.bar(x: Float, y: Float, w: Float, h: Float, color: androidx.compose.ui.graphics.Color, rounded: Boolean) {
    if (!rounded) { drawRect(color, Offset(x, y), Size(w, h)); return }
    val r = CornerRadius(minOf(4.dp.toPx(), w / 2, h))
    drawPath(Path().apply { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), topLeft = r, topRight = r)) }, color)
}
