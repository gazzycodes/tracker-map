package com.urujlabs.trackermap.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import com.urujlabs.trackermap.core.insight.Period
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.Chevron
import com.urujlabs.trackermap.ui.components.FitText
import com.urujlabs.trackermap.ui.components.OpenRow
import com.urujlabs.trackermap.ui.components.Segments
import com.urujlabs.trackermap.ui.components.SmallButton
import com.urujlabs.trackermap.ui.components.tap
import com.urujlabs.trackermap.ui.model.HistoryUi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.ActionButton
import com.urujlabs.trackermap.ui.components.AppIcon
import com.urujlabs.trackermap.ui.components.Dot
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.Globe
import com.urujlabs.trackermap.ui.components.LocalRoomy
import androidx.compose.ui.platform.LocalDensity
import com.urujlabs.trackermap.ui.components.Ring
import com.urujlabs.trackermap.ui.components.SectionLabel
import com.urujlabs.trackermap.ui.components.Stat
import com.urujlabs.trackermap.ui.components.caption
import com.urujlabs.trackermap.ui.model.AlertUi
import com.urujlabs.trackermap.ui.model.LiveEvent
import com.urujlabs.trackermap.ui.model.PulseState
import com.urujlabs.trackermap.ui.model.SystemScreen
import com.urujlabs.trackermap.ui.model.Tone
import com.urujlabs.trackermap.ui.model.TodayKind
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Home: the globe, today's numbers, the three alerts that matter, and the live feed. */
@Composable
fun PulseScreen(s: PulseState, actions: UiActions, onOpenAlerts: () -> Unit, onOpenApps: () -> Unit = {}, contentPadding: PaddingValues, history: HistoryUi = HistoryUi(), move: com.urujlabs.trackermap.ui.model.MoveUi = com.urujlabs.trackermap.ui.model.MoveUi()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { PulseHeader(s, actions) }
        if (move.oldId != null && !move.hidden) item { MoveCard(move, actions) }
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1.05f), contentAlignment = Alignment.Center) {
                Globe(s.landLat, s.landLon, s.arcs, s.homeLat, s.homeLon, Modifier.fillMaxSize().alpha(if (s.vpnOn) 1f else 0.55f), live = s.vpnOn, hint = s.vpnOn)
                if (!s.vpnOn) OffOverlay(s, actions)
            }
        }
        item {
            Segments(Period.entries, history.period, { it.label }, Modifier.padding(top = 10.dp, bottom = 10.dp), does = "Show these numbers") { actions.setPeriod(it) }
        }
        item { if (history.period == Period.TODAY) StatsCard(s, actions) else HistoryCard(history) }
        if (s.privateDnsWarning) item { PrivateDnsHint(actions) }
        if (s.topAlerts.isNotEmpty()) {
            item { SectionLabel("Needs a look") }
            items(s.topAlerts, key = { "a" + it.key }) { a -> AlertMini(a, onOpenAlerts); Spacer(Modifier.size(8.dp)) }
        }
        // Which apps did what today, the ones that reached trackers most first. Hidden until there is
        // something to show or monitoring is on, so a first run isn't a list of blanks.
        if (s.topApps.isNotEmpty() || s.vpnOn) {
            item { TopAppsHeader(s, onOpenApps) }
            if (s.topApps.isEmpty()) {
                item { Text("Apps that connect today show here, the ones that reach trackers most first.", color = Palette.Muted, fontSize = 14.sp) }
            } else {
                item {
                    GlassCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        s.topApps.forEachIndexed { i, a ->
                            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 44.dp).height(1.dp).background(Palette.Faint.copy(alpha = 0.5f)))
                            TopAppRow(a, actions)
                        }
                    }
                }
            }
        }
        item { SectionLabel(if (s.feed.isEmpty()) "Live" else "Live · ${Format.plural(s.apps, "app")} online today") }
        if (s.feed.isEmpty()) {
            item { Text(if (s.vpnOn) "Monitoring is on. Connections show here as your apps use the internet." else "Turn on monitoring to see connections as they happen.", color = Palette.Muted, fontSize = 14.sp) }
        }
        items(s.feed, key = { "e" + it.id }) { e -> FeedRow(e, s.use24h, actions) }
    }
}

@Composable
private fun PulseHeader(s: PulseState, actions: UiActions) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Tracker Map", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Palette.Text, letterSpacing = (-0.4).sp)
            val rate = if (s.vpnOn) "↑ ${Format.bytes(s.upRate)}/s   ↓ ${Format.bytes(s.downRate)}/s" else if (s.starting) "Starting…" else "Monitoring is off"
            Text(rate, style = Type.Mono)
        }
        PowerSwitch(s.vpnOn, s.starting) { actions.toggleVpn(!s.vpnOn) }
    }
}

@Composable
private fun PowerSwitch(on: Boolean, starting: Boolean, onToggle: () -> Unit) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val onClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onToggle() }
    val color by animateColorAsState(if (on) Palette.Cyan else if (starting) Palette.Amber else Palette.Muted, label = "c")
    // One ring spreads out when monitoring turns on; after that the button is still.
    val ring = remember { Animatable(1f) }
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) { if (on && !was) { ring.snapTo(0f); ring.animateTo(1f, tween(700)) }; was = on }
    Box(
        Modifier.size(52.dp)
            .drawBehind { if (ring.value < 1f) drawCircle(color.copy(alpha = 0.6f * (1 - ring.value)), size.minDimension / 2 * (1f + 0.45f * ring.value), style = Stroke(2.dp.toPx())) }
            .clip(RoundedCornerShape(50)).background(color.copy(alpha = if (on) 0.18f else 0.10f))
            .border(1.5.dp, color.copy(alpha = if (on) 0.9f else 0.7f), RoundedCornerShape(50))
            .clickable(onClickLabel = if (on) "Turn monitoring off" else "Turn monitoring on", role = androidx.compose.ui.semantics.Role.Switch, onClick = onClick)
            // Screen readers (and the automated tests) need a name for a button that is only a drawing.
            .named(if (on) "Monitoring on" else "Monitoring off"),
        contentAlignment = Alignment.Center,
    ) {
        // Drawn, not a font glyph: many phone fonts have no power symbol and show an empty box.
        Canvas(Modifier.size(22.dp)) {
            val w = 2.2.dp.toPx()
            val r = size.minDimension / 2 - w
            drawArc(color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
                topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2, r * 2), style = Stroke(w, cap = StrokeCap.Round))
            drawLine(color, Offset(center.x, center.y - r - w * 0.3f), Offset(center.x, center.y - r * 0.15f), strokeWidth = w, cap = StrokeCap.Round)
        }
    }
}

private fun Modifier.named(label: String) =
    this.then(Modifier.semantics { contentDescription = label })

@Composable
private fun OffOverlay(s: PulseState, actions: UiActions) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (s.starting) "Starting…" else "See who your apps talk to", color = Palette.Text, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.size(12.dp))
        if (!s.starting) ActionButton("Turn on monitoring", filled = true) { actions.toggleVpn(true) }
        s.vpnProblem?.let { Text(it, color = Palette.Amber, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 10.dp, start = 24.dp, end = 24.dp)) }
    }
}

@Composable
private fun StatsCard(s: PulseState, actions: UiActions) {
    GlassCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                // An unlimited plan has nothing to fill against, so the ring stays empty and only shows usage.
                Ring(if (s.ringBytes > 0) s.periodBytes.toFloat() / s.ringBytes else 0f, Modifier.fillMaxSize(), width = 7.dp)
                Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    FitText(Format.bytes(if (s.ringBytes > 0) s.periodBytes else s.mobileBytes), Type.NumberSmall.copy(fontSize = 14.sp), smallest = 8f)
                    s.mobileCost?.let { FitText(it, Type.Mono.copy(color = Palette.Amber, fontSize = 12.sp), smallest = 8f) }
                }
            }
            Spacer(Modifier.width(14.dp))
            val score = @Composable { s.phoneScore?.let { Text("Score $it", style = Type.Mono.copy(color = Palette.grade(gradeOf(it)), fontWeight = FontWeight.SemiBold)) } }
            val blocked = @Composable { if (s.blocked > 0) Text("${Format.count(s.blocked.toLong())} blocked", style = Type.Mono) }
            Column(Modifier.weight(1f)) {
                if (LocalRoomy.current) {
                    Text(dataLine(s), style = Type.Mono.copy(lineHeight = 17.sp))
                    Spacer(Modifier.size(8.dp))
                    Row { blocked(); Spacer(Modifier.weight(1f)); score() }
                } else { score(); Spacer(Modifier.size(4.dp)); blocked() }
            }
        }
        if (!LocalRoomy.current) Text(dataLine(s), style = Type.Mono.copy(lineHeight = 17.sp), modifier = Modifier.padding(4.dp))
        Spacer(Modifier.size(10.dp))
        // Each number opens today's list behind it.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(s.connections.toLong(), "connections", TodayKind.CONNECTIONS, actions, Modifier.weight(1f))
            StatTile(s.trackers.toLong(), "to trackers", TodayKind.TRACKERS, actions, Modifier.weight(1f), Palette.Amber)
        }
        Spacer(Modifier.size(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(s.companies.toLong(), "companies", TodayKind.COMPANIES, actions, Modifier.weight(1f))
            StatTile(s.countries.toLong(), "countries", TodayKind.COUNTRIES, actions, Modifier.weight(1f))
        }
    }
}

/** A Pulse number that opens its list. */
@Composable
private fun StatTile(value: Long, label: String, kind: TodayKind, actions: UiActions, modifier: Modifier, color: androidx.compose.ui.graphics.Color = Palette.Text) {
    Row(
        modifier.tap("Show the list") { actions.openToday(kind) }
            .background(Palette.Cyan.copy(alpha = 0.07f)).border(1.dp, Palette.Cyan.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .semantics { contentDescription = "$value ${caption(value, label)} today. Opens the list." }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Stat(value, label, Modifier.weight(1f), color)
        Chevron()
    }
}

/** One plain line on where today's data went, each kind of network on its own. */
internal fun dataLine(s: PulseState): String {
    val wifi = (s.todayBytes - s.mobileBytes - s.free5gBytes - s.roamingBytes - s.hotspotWifiBytes).coerceAtLeast(0)
    return buildString {
        append(
            when {
                s.ringBytes <= 0 -> "Mobile data today, unlimited plan"
                s.periodLabel == "this month" -> "Mobile data this month, of ${Format.bytes(s.ringBytes)}"
                else -> "Mobile data today, of your daily ${Format.bytes(s.ringBytes)}"
            },
        )
        if (s.free5gBytes > 0) append(" · 5G ${Format.bytes(s.free5gBytes)} not counted")
        if (s.roamingBytes > 0) append(" · Roaming ${Format.bytes(s.roamingBytes)}")
        if (s.hotspotWifiBytes > 0) append(" · Hotspot ${Format.bytes(s.hotspotWifiBytes)}")
        if (wifi > 0) append(" · Wi-Fi ${Format.bytes(wifi)}")
    }
}

internal fun gradeOf(score: Int) = when { score >= 85 -> "A"; score >= 70 -> "B"; score >= 55 -> "C"; score >= 40 -> "D"; else -> "F" }

@Composable
private fun PrivateDnsHint(actions: UiActions) {
    Spacer(Modifier.size(10.dp))
    GlassCard(Modifier.fillMaxWidth()) {
        Text("Private DNS is on", color = Palette.Text, fontWeight = FontWeight.SemiBold)
        Text(
            "That's fine to keep, for example to block ads. Most connections still get their name from the secure connection itself; " +
                "a few will show only an address.",
            color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.size(10.dp))
        Buttons {
            ActionButton("Got it") { actions.hidePrivateDnsNote() }
            ActionButton("DNS settings") { actions.openSystemSettings(SystemScreen.PRIVATE_DNS) }
        }
    }
}

@Composable
private fun AlertMini(a: AlertUi, onOpen: () -> Unit) {
    val c = Palette.severity(a.severity)
    GlassCard(Modifier.fillMaxWidth(), accent = c, padding = PaddingValues(14.dp), does = "Open Alerts", onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(a.pkg, a.appLabel ?: "!", 32.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp, maxLines = if (LocalRoomy.current) 3 else 6, overflow = TextOverflow.Ellipsis)
                Text(a.whenText, style = Type.Mono.copy(color = c))
            }
        }
    }
}

@Composable
private fun TopAppsHeader(s: PulseState, onOpenApps: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Top apps today", Modifier.weight(1f))
        SmallButton("See all", modifier = Modifier.padding(top = 12.dp, bottom = 4.dp), opens = true, does = "Open the Apps tab") { onOpenApps() }
    }
}

/** An app's day in one row: who it is, what it reached, and a tap opens the app's page. */
@Composable
private fun TopAppRow(a: com.urujlabs.trackermap.ui.model.TopAppUi, actions: UiActions) {
    val roomy = LocalRoomy.current
    val detail = buildString {
        append(Format.plural(a.companies, "company", "companies"))
        append(" · ").append(Format.bytes(a.bytes))
        if (a.blockedTrackers > 0) append(" · ").append(a.blockedTrackers).append(" blocked")
    }
    Row(
        Modifier.fillMaxWidth().tap("Open the app") { actions.openApp(a.pkg) }
            .semantics { contentDescription = "${a.label}: ${a.trackers} connections to trackers today, $detail. Opens the app." }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(a.pkg, a.label, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.label, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!roomy) Text("${a.trackers} to trackers", style = Type.Mono.copy(color = if (a.trackers > 0) Palette.Amber else Palette.Muted))
            Text(detail, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (roomy) Spacer(Modifier.width(10.dp))
        if (roomy) Column(horizontalAlignment = Alignment.End) {
            Text("${a.trackers}", style = Type.NumberSmall.copy(fontSize = 18.sp, color = if (a.trackers > 0) Palette.Amber else Palette.Muted))
            Text("to trackers", style = Type.Mono.copy(fontSize = 10.sp))
        }
        Spacer(Modifier.width(8.dp))
        Chevron()
    }
}

private val time24 = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
private val time12 = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("h:mm:ss a", Locale.ENGLISH) }

@Composable
private fun FeedRow(e: LiveEvent, use24h: Boolean, actions: UiActions) {
    val c = Palette.tone(e.tone)
    OpenRow("Open the app", e.pkg?.let { p -> { actions.openApp(p) } }, vertical = 6.dp) {
        val time = (if (use24h) time24 else time12).get()!!.format(Date(e.atMs))
        val roomy = LocalRoomy.current
        if (roomy) Text(time, style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, softWrap = false, modifier = Modifier.width(with(LocalDensity.current) { (if (use24h) 62 else 76).sp.toDp() }))
        Dot(c, 6.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${e.appLabel} → ${e.destination}", color = if (e.tone == Tone.BLOCKED) Palette.Grey else Palette.Text, fontSize = 14.sp, lineHeight = 18.sp,
                maxLines = if (roomy) 1 else 3, overflow = TextOverflow.Ellipsis, textDecoration = if (e.blocked) TextDecoration.LineThrough else null,
            )
            Text("${e.flag} " + listOf(e.owner, e.countryName).filter { it.isNotBlank() }.joinToString(" · "), color = c, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!roomy) Text(listOfNotNull(time, Format.bytes(e.upBytes + e.downBytes).takeIf { e.upBytes + e.downBytes > 0 }).joinToString(" · "), style = Type.Mono.copy(fontSize = 11.sp))
        }
        if (roomy && e.upBytes + e.downBytes > 0) Text(Format.bytes(e.upBytes + e.downBytes), style = Type.Mono.copy(fontSize = 11.sp))
    }
}
