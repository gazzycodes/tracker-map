package com.ailegr.trackermap.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.ui.components.AppIcon
import com.ailegr.trackermap.ui.components.EmptyNote
import com.ailegr.trackermap.ui.components.Pill
import com.ailegr.trackermap.ui.components.ToggleRow
import com.ailegr.trackermap.ui.components.SectionLabel
import com.ailegr.trackermap.ui.components.ScreenTitle
import com.ailegr.trackermap.ui.model.NightState
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** What the phone did while you slept: a 24-hour dial and the apps that were busy in the quiet hours. */
@Composable
fun NightScreen(n: NightState, actions: UiActions, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("Night", n.subtitle) }
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp), contentAlignment = Alignment.Center) {
                Dial(n)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Format.bytes(n.screenOffBytes), style = Type.Number)
                    Text("with the screen off", style = Type.Label)
                }
            }
        }
        item {
            Row(Modifier.padding(bottom = 4.dp)) {
                Legend(Palette.Cyan, "screen on"); Spacer(Modifier.width(16.dp)); Legend(Palette.Magenta, "screen off"); Spacer(Modifier.width(16.dp)); Legend(Palette.Amber.copy(alpha = 0.4f), if (n.fromSleep) "asleep" else "quiet hours")
            }
        }
        n.note?.let { note -> item { Text(note, style = Type.Mono.copy(color = Palette.Amber), modifier = Modifier.padding(vertical = 6.dp)) } }
        item { SectionLabel(if (n.fromSleep) "Busy while your screen was off" else "Busy in the quiet hours") }
        if (n.apps.isEmpty()) item { EmptyNote(n.emptyText) }
        items(n.apps, key = { it.pkg }) { a ->
            Row(Modifier.fillMaxWidth().clickable { actions.openApp(a.pkg) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg, a.label, 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("${a.timeText} · ${Format.plural(a.connections, "connection")}", style = Type.Mono)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("↑ ${Format.bytes(a.up)}", style = Type.Mono.copy(color = if (a.up > 1_000_000) Palette.Magenta else Palette.Text))
                    Text("↓ ${Format.bytes(a.down)}", style = Type.Mono)
                }
            }
        }
        item { SectionLabel("When is night?") }
        item { NightSettings(n, actions) }
    }
}

private val fromChoices = listOf(21, 22, 23, 0, 1, 2)
private val toChoices = listOf(5, 6, 7, 8, 9, 10)

/** Night follows when the screen was really off; the quiet hours are used when it can't tell, or always if auto is off. */
@Composable
private fun NightSettings(n: NightState, actions: UiActions) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        ToggleRow(
            "Follow my sleep",
            "Uses the longest time your screen was off overnight. Glances at the clock don't count.",
            n.auto,
        ) { actions.setNightAuto(it) }
        Text(
            if (n.auto) "Quiet hours, used when your screen wasn't off long enough to tell" else "Quiet hours",
            style = Type.Label, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
        )
        Text("From", style = Type.Mono, modifier = Modifier.padding(bottom = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (h in fromChoices) { Pill(hour(h), n.fixedFromHour == h) { actions.setQuietHours(h, n.fixedToHour) }; Spacer(Modifier.width(8.dp)) }
        }
        Text("To", style = Type.Mono, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (h in toChoices) { Pill(hour(h), n.fixedToHour == h) { actions.setQuietHours(n.fixedFromHour, h) }; Spacer(Modifier.width(8.dp)) }
        }
    }
}

private fun hour(h: Int) = when { h == 0 -> "12 AM"; h < 12 -> "$h AM"; h == 12 -> "12 PM"; else -> "${h - 12} PM" }

@Composable
private fun Legend(c: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        com.ailegr.trackermap.ui.components.Dot(c, 8.dp); Spacer(Modifier.width(6.dp)); Text(text, style = Type.Mono)
    }
}

/** 24 spokes, midnight at the top; each spoke's length shows that hour's data. */
@Composable
private fun Dial(n: NightState) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(size.width / 2, size.height / 2)
        val outer = size.minDimension / 2 - 46f
        val inner = outer * 0.46f
        val span = outer - inner
        // Quiet hours: a faint wedge and a bright rim just outside the spokes.
        val sweep = (((n.quietTo - n.quietFrom) % 24f + 24f) % 24f).coerceAtLeast(0.25f) * 15f
        val start = -90f + n.quietFrom * 15f
        drawArc(
            Palette.Amber.copy(alpha = 0.05f), start, sweep, false,
            topLeft = Offset(c.x - outer + span / 2, c.y - outer + span / 2), size = Size((outer - span / 2) * 2, (outer - span / 2) * 2), style = Stroke(span),
        )
        val rim = outer + 6f
        drawArc(Palette.Amber.copy(alpha = 0.7f), start, sweep, false, topLeft = Offset(c.x - rim, c.y - rim), size = Size(rim * 2, rim * 2), style = Stroke(5f, cap = StrokeCap.Round))
        drawCircle(Palette.Edge, inner, c, style = Stroke(1f))
        val max = (n.hours.maxOfOrNull { it.screenOnBytes + it.screenOffBytes } ?: 0L).coerceAtLeast(1L).toFloat()
        for (h in n.hours) {
            val ang = Math.toRadians(-90.0 + h.hour * 15 + 7.5)
            val dir = Offset(cos(ang).toFloat(), sin(ang).toFloat())
            val total = (h.screenOnBytes + h.screenOffBytes).toFloat()
            // Square root so a quiet hour still shows a nub next to a busy one.
            val len = span * 0.92f * sqrt(total / max)
            val offLen = if (total > 0) len * (h.screenOffBytes / total) else 0f
            val a = c + dir * (inner + 4f)
            val mid = a + dir * (len - offLen)
            val end = a + dir * len
            val w = (outer * 0.035f).coerceAtLeast(4f)
            if (len - offLen > 0.5f) drawLine(Palette.Cyan, a, mid, strokeWidth = w, cap = StrokeCap.Round)
            if (offLen > 0.5f) drawLine(Palette.Magenta, mid, end, strokeWidth = w, cap = StrokeCap.Round)
            if (total == 0f) drawCircle(Palette.Faint, 2f, a)
        }
        // Hour labels at midnight, 6 AM, noon and 6 PM.
        listOf("12A", "6A", "12P", "6P").forEachIndexed { k, label ->
            val ang = Math.toRadians(-90.0 + k * 90)
            val d = Offset(cos(ang).toFloat(), sin(ang).toFloat())
            val m = measurer.measure(label, Type.Mono.copy(fontSize = 10.sp))
            val p = c + d * (outer + 28f)
            drawText(m, topLeft = Offset(p.x - m.size.width / 2, p.y - m.size.height / 2))
        }
    }
}
