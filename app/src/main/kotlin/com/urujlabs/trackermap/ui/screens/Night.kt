package com.urujlabs.trackermap.ui.screens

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
import androidx.compose.foundation.layout.size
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
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.AppIcon
import com.urujlabs.trackermap.ui.components.EmptyNote
import com.urujlabs.trackermap.ui.components.Pill
import com.urujlabs.trackermap.ui.components.ToggleRow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.FitText
import com.urujlabs.trackermap.ui.components.LocalRoomy
import com.urujlabs.trackermap.ui.components.OpenRow
import com.urujlabs.trackermap.ui.components.ShowAll
import com.urujlabs.trackermap.ui.components.SmallButton
import com.urujlabs.trackermap.ui.components.drawIn
import com.urujlabs.trackermap.ui.components.SectionLabel
import com.urujlabs.trackermap.ui.components.ScreenTitle
import com.urujlabs.trackermap.ui.model.NightState
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** What the phone did while you slept: a 24-hour dial and the apps that were busy in the quiet hours. */
@Composable
fun NightScreen(n: NightState, actions: UiActions, contentPadding: PaddingValues) {
    var changing by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("Night", n.subtitle) }
        // Up here, not under the apps: that list gets longer every night.
        item { NightSettings(n, actions, changing) { changing = it } }
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp), contentAlignment = Alignment.Center) {
                Dial(n)
                // Kept inside the inner circle whatever the text size.
                Column(Modifier.fillMaxWidth(0.36f), horizontalAlignment = Alignment.CenterHorizontally) {
                    FitText(Format.bytes(n.screenOffBytes), Type.Number)
                    FitText("with the screen off", Type.Label.copy(letterSpacing = 0.5.sp), smallest = 7f)
                }
            }
        }
        item {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Legend(Palette.Cyan, "screen on"); Legend(Palette.Magenta, "screen off"); Legend(Palette.Amber.copy(alpha = 0.7f), if (n.fromSleep) "asleep" else "quiet hours")
            }
        }
        n.note?.let { note -> item { Text(note, style = Type.Mono.copy(color = Palette.Amber), modifier = Modifier.padding(vertical = 6.dp)) } }
        item { SectionLabel(if (n.fromSleep) "Busy while your screen was off" else "Busy in the quiet hours") }
        if (n.apps.isEmpty()) item { EmptyNote(n.emptyText) }
        items(if (all) n.apps else n.apps.take(FIRST_APPS), key = { it.pkg }) { a ->
            OpenRow("Open the app", { actions.openApp(a.pkg) }) {
                AppIcon(a.pkg, a.label, 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp)
                    Text("${a.timeText} · ${Format.plural(a.connections, "connection")}", style = Type.Mono)
                    if (!LocalRoomy.current) Row { UpDown(a.up, a.down) { Spacer(Modifier.width(12.dp)) } }
                }
                if (LocalRoomy.current) {
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) { UpDown(a.up, a.down) }
                }
            }
        }
        item { ShowAll(n.apps.size, FIRST_APPS, "apps", all) { all = it } }
    }
}

private const val FIRST_APPS = 6

@Composable
private fun UpDown(up: Long, down: Long, between: @Composable () -> Unit = {}) {
    Text("↑ ${Format.bytes(up)}", style = Type.Mono.copy(color = if (up > 1_000_000) Palette.Magenta else Palette.Text))
    between()
    Text("↓ ${Format.bytes(down)}", style = Type.Mono)
}

private val fromChoices = listOf(21, 22, 23, 0, 1, 2)
private val toChoices = listOf(5, 6, 7, 8, 9, 10)

/**
 * How night is set, in one line, with the choices folded behind Change. Night follows when the screen was really off; the
 * quiet hours are used when it can't tell, or always if that is turned off.
 */
@Composable
private fun NightSettings(n: NightState, actions: UiActions, open: Boolean, onOpen: (Boolean) -> Unit) {
    val hours = "${hour(n.fixedFromHour)} to ${hour(n.fixedToHour)}"
    GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("When is night?", color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(if (n.auto) "When your screen is off for long. If it can't tell, $hours." else "Always $hours", color = Palette.Muted, fontSize = 13.sp, lineHeight = 17.sp)
            }
            if (LocalRoomy.current) { Spacer(Modifier.width(10.dp)); ChangeButton(open, onOpen) }
        }
        if (!LocalRoomy.current) { Spacer(Modifier.size(8.dp)); ChangeButton(open, onOpen) }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                ToggleRow(
                    "Follow my sleep",
                    "Uses the longest time your screen was off overnight. Glances at the clock don't count.",
                    n.auto,
                ) { actions.setNightAuto(it) }
                Text(
                    if (n.auto) "Quiet hours, used when your screen wasn't off long enough to tell" else "Quiet hours",
                    color = Palette.Text, fontSize = 14.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                )
                Text("From", style = Type.Mono, modifier = Modifier.padding(bottom = 4.dp))
                Buttons { for (h in fromChoices) Pill(hour(h), n.fixedFromHour == h) { actions.setQuietHours(h, n.fixedToHour) } }
                Text("To", style = Type.Mono, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                Buttons { for (h in toChoices) Pill(hour(h), n.fixedToHour == h) { actions.setQuietHours(n.fixedFromHour, h) } }
            }
        }
    }
}

@Composable
private fun ChangeButton(open: Boolean, onOpen: (Boolean) -> Unit) =
    SmallButton(if (open) "Done" else "Change", does = if (open) "Close these settings" else "Change when night is") { onOpen(!open) }

private fun hour(h: Int) = when { h == 0 -> "12 AM"; h < 12 -> "$h AM"; h == 12 -> "12 PM"; else -> "${h - 12} PM" }

@Composable
private fun Legend(c: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        com.urujlabs.trackermap.ui.components.Dot(c, 8.dp); Spacer(Modifier.width(6.dp)); Text(text, style = Type.Mono)
    }
}

/** 24 spokes, midnight at the top; each spoke's length shows that hour's data. */
@Composable
private fun Dial(n: NightState) {
    val measurer = rememberTextMeasurer()
    // The spokes grow out once when the screen opens.
    val grow = drawIn(Unit)
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(size.width / 2, size.height / 2)
        // Room for the hour names outside the rim. In dp, so the middle is as wide on every screen.
        val outer = size.minDimension / 2 - 17.dp.toPx()
        val inner = outer * 0.46f
        val span = outer - inner
        // Quiet hours: a faint wedge and a bright rim just outside the spokes.
        val sweep = (((n.quietTo - n.quietFrom) % 24f + 24f) % 24f).coerceAtLeast(0.25f) * 15f
        val start = -90f + n.quietFrom * 15f
        drawArc(
            Palette.Amber.copy(alpha = 0.05f), start, sweep, false,
            topLeft = Offset(c.x - outer + span / 2, c.y - outer + span / 2), size = Size((outer - span / 2) * 2, (outer - span / 2) * 2), style = Stroke(span),
        )
        val rim = outer + 2.dp.toPx()
        drawArc(Palette.Amber.copy(alpha = 0.7f), start, sweep, false, topLeft = Offset(c.x - rim, c.y - rim), size = Size(rim * 2, rim * 2), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(Palette.Faint.copy(alpha = 0.6f), inner, c, style = Stroke(1f))
        val max = (n.hours.maxOfOrNull { it.screenOnBytes + it.screenOffBytes } ?: 0L).coerceAtLeast(1L).toFloat()
        for (h in n.hours) {
            val ang = Math.toRadians(-90.0 + h.hour * 15 + 7.5)
            val dir = Offset(cos(ang).toFloat(), sin(ang).toFloat())
            val total = (h.screenOnBytes + h.screenOffBytes).toFloat()
            // Square root so a quiet hour still shows a nub next to a busy one.
            val len = span * 0.92f * sqrt(total / max) * grow
            val offLen = if (total > 0) len * (h.screenOffBytes / total) else 0f
            val a = c + dir * (inner + 1.5.dp.toPx())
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
            val p = c + d * (outer + 10.dp.toPx())
            drawText(m, topLeft = Offset(p.x - m.size.width / 2, p.y - m.size.height / 2))
        }
    }
}
