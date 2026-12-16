package com.uruj.trackermap.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import com.uruj.trackermap.core.insight.Format
import com.uruj.trackermap.ui.components.ActionButton
import com.uruj.trackermap.ui.components.AppIcon
import com.uruj.trackermap.ui.components.Dot
import com.uruj.trackermap.ui.components.GlassCard
import com.uruj.trackermap.ui.components.Globe
import com.uruj.trackermap.ui.components.Ring
import com.uruj.trackermap.ui.components.SectionLabel
import com.uruj.trackermap.ui.components.Stat
import com.uruj.trackermap.ui.model.AlertUi
import com.uruj.trackermap.ui.model.LiveEvent
import com.uruj.trackermap.ui.model.PulseState
import com.uruj.trackermap.ui.model.SystemScreen
import com.uruj.trackermap.ui.model.Tone
import com.uruj.trackermap.ui.model.TodayKind
import com.uruj.trackermap.ui.model.UiActions
import com.uruj.trackermap.ui.theme.Palette
import com.uruj.trackermap.ui.theme.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Home: the globe, today's numbers, the three alerts that matter, and the live feed. */
@Composable
fun PulseScreen(s: PulseState, actions: UiActions, onOpenAlerts: () -> Unit, onOpenApps: () -> Unit = {}, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { PulseHeader(s, actions) }
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1.05f), contentAlignment = Alignment.Center) {
                Globe(s.landLat, s.landLon, s.arcs, s.homeLat, s.homeLon, Modifier.fillMaxSize().alpha(if (s.vpnOn) 1f else 0.55f))
                if (!s.vpnOn) OffOverlay(s, actions)
            }
        }
        item { StatsCard(s, actions) }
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
    val glow = rememberInfiniteTransition(label = "pw").animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(1400), androidx.compose.animation.core.RepeatMode.Reverse), label = "g")
    val color by animateColorAsState(if (on) Palette.Cyan else if (starting) Palette.Amber else Palette.Grey, label = "c")
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = if (on) 0.15f * glow.value + 0.05f else 0.08f))
            .border(1.5.dp, color.copy(alpha = if (on) glow.value else 0.6f), RoundedCornerShape(50))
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
        Text(if (s.starting) "Starting…" else "See who your apps talk to", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.size(12.dp))
        if (!s.starting) ActionButton("Turn on monitoring", filled = true) { actions.toggleVpn(true) }
        s.vpnProblem?.let { Text(it, color = Palette.Amber, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 10.dp, start = 24.dp, end = 24.dp)) }
    }
}

@Composable
private fun StatsCard(s: PulseState, actions: UiActions) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                // An unlimited plan has nothing to fill against, so the ring stays empty and only shows usage.
                Ring(if (s.ringBytes > 0) s.periodBytes.toFloat() / s.ringBytes else 0f, Modifier.fillMaxSize(), width = 7.dp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Format.bytes(if (s.ringBytes > 0) s.periodBytes else s.mobileBytes), style = Type.NumberSmall.copy(fontSize = 14.sp))
                    s.mobileCost?.let { Text(it, style = Type.Mono.copy(color = Palette.Amber, fontSize = 12.sp)) }
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Each number opens today's list behind it.
                Row {
                    StatTile(s.connections.toLong(), "connections", TodayKind.CONNECTIONS, actions, Modifier.weight(1f))
                    StatTile(s.trackers.toLong(), "to trackers", TodayKind.TRACKERS, actions, Modifier.weight(1f), Palette.Amber)
                }
                Row {
                    StatTile(s.companies.toLong(), "companies", TodayKind.COMPANIES, actions, Modifier.weight(1f))
                    StatTile(s.countries.toLong(), "countries", TodayKind.COUNTRIES, actions, Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.size(12.dp))
        // The data line gets the full width; blocked and score sit on their own line so nothing is squeezed on narrow phones.
        Text(dataLine(s), style = Type.Mono)
        Spacer(Modifier.size(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.blocked > 0) Text("${s.blocked} blocked", style = Type.Mono.copy(color = Palette.Grey))
            Spacer(Modifier.weight(1f))
            Text("Score ${s.phoneScore}", style = Type.Mono.copy(color = Palette.grade(gradeOf(s.phoneScore))))
        }
    }
}

/** A Pulse number that opens its list: a press shows on the tile and the phone gives a small tick. */
@Composable
private fun StatTile(value: Long, label: String, kind: TodayKind, actions: UiActions, modifier: Modifier, color: androidx.compose.ui.graphics.Color = Palette.Text) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Show the list") {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                actions.openToday(kind)
            }
            .semantics { contentDescription = "$value $label today. Opens the list." }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Stat(value, "$label ›", color = color)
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
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Got it") { actions.hidePrivateDnsNote() }
            ActionButton("DNS settings") { actions.openSystemSettings(SystemScreen.PRIVATE_DNS) }
        }
    }
}

@Composable
private fun AlertMini(a: AlertUi, onOpen: () -> Unit) {
    val c = Palette.severity(a.severity)
    GlassCard(Modifier.fillMaxWidth(), accent = c, padding = PaddingValues(14.dp), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(a.pkg, a.appLabel ?: "!", 32.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(a.whenText, style = Type.Mono.copy(color = c))
            }
        }
    }
}

@Composable
private fun TopAppsHeader(s: PulseState, onOpenApps: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Top apps today", Modifier.weight(1f))
        Text(
            "See all ›",
            style = Type.Mono.copy(color = Palette.Cyan),
            modifier = Modifier.padding(top = 12.dp).clip(RoundedCornerShape(8.dp))
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open the Apps tab") { onOpenApps() }
                .padding(horizontal = 6.dp, vertical = 6.dp),
        )
    }
}

/** An app's day in one row: who it is, what it reached, and a tap opens the app's page. */
@Composable
private fun TopAppRow(a: com.uruj.trackermap.ui.model.TopAppUi, actions: UiActions) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val detail = buildString {
        append(Format.plural(a.companies, "company", "companies"))
        append(" · ").append(Format.bytes(a.bytes))
        if (a.blockedTrackers > 0) append(" · ").append(a.blockedTrackers).append(" blocked")
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open the app") {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                actions.openApp(a.pkg)
            }
            .semantics { contentDescription = "${a.label}: ${a.trackers} connections to trackers today, $detail. Opens the app." }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(a.pkg, a.label, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.label, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = Palette.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("${a.trackers}", style = Type.NumberSmall.copy(fontSize = 18.sp, color = if (a.trackers > 0) Palette.Amber else Palette.Muted))
            Text("to trackers", style = Type.Mono.copy(fontSize = 10.sp))
        }
    }
}

private val time24 = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
private val time12 = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("h:mm:ss a", Locale.ENGLISH) }

@Composable
private fun FeedRow(e: LiveEvent, use24h: Boolean, actions: UiActions) {
    val c = Palette.tone(e.tone)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = e.pkg != null) { e.pkg?.let(actions::openApp) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text((if (use24h) time24 else time12).get()!!.format(Date(e.atMs)), style = Type.Mono.copy(fontSize = 11.sp), modifier = Modifier.width(if (use24h) 62.dp else 76.dp))
        Dot(c, 6.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${e.appLabel} → ${e.destination}", color = if (e.tone == Tone.BLOCKED) Palette.Grey else Palette.Text, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textDecoration = if (e.blocked) TextDecoration.LineThrough else null,
            )
            Text("${e.flag} " + listOf(e.owner, e.countryName).filter { it.isNotBlank() }.joinToString(" · "), color = c.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (e.upBytes + e.downBytes > 0) Text(Format.bytes(e.upBytes + e.downBytes), style = Type.Mono.copy(fontSize = 11.sp))
    }
}
