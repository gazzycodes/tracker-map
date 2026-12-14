package com.ailegr.trackermap.ui.screens

import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.core.model.Severity
import com.ailegr.trackermap.ui.components.ActionButton
import com.ailegr.trackermap.ui.components.AppIcon
import com.ailegr.trackermap.ui.components.GlassCard
import com.ailegr.trackermap.ui.components.KeyValue
import com.ailegr.trackermap.ui.components.ScreenTitle
import com.ailegr.trackermap.ui.components.SectionLabel
import com.ailegr.trackermap.ui.model.ReceiptState
import com.ailegr.trackermap.ui.model.ScanState
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

enum class MorePage { MENU, SCAN, RECEIPT, SETTINGS, SEARCH }

@Composable
fun MoreMenu(open: (MorePage) -> Unit, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("More") }
        item { MenuCard("Search", "Find any app, company or server in your history.", Palette.Text) { open(MorePage.SEARCH) } }
        item { MenuCard("Spyware scan", "Check every app for stalkerware and spying signs.", Palette.Magenta) { open(MorePage.SCAN) } }
        item { MenuCard("Today's receipt", "Your phone's day on one card, ready to share.", Palette.Amber) { open(MorePage.RECEIPT) } }
        item { MenuCard("Settings", "Data plan, blocking, notifications, desktop view, export.", Palette.Cyan) { open(MorePage.SETTINGS) } }
    }
}

@Composable
private fun MenuCard(title: String, sub: String, accent: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(vertical = 6.dp), accent = accent, onClick = onClick) {
        Text(title, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text(sub, color = Palette.Muted, fontSize = 13.sp)
    }
}

@Composable
fun BackRow(title: String, onBack: () -> Unit) {
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", color = Palette.Cyan, fontSize = 34.sp, modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp))
        Text(title, color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** One big button. While it runs, rings sweep outward. */
@Composable
fun ScanScreen(s: ScanState, actions: UiActions, onBack: () -> Unit, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { BackRow("Spyware scan", onBack) }
        item {
            Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                val t = rememberInfiniteTransition(label = "scan")
                val wave by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "w")
                val color = when {
                    s.running -> Palette.Cyan
                    s.findings.any { it.severity == Severity.DANGER } -> Palette.Magenta
                    s.findings.any { it.severity == Severity.WARNING } -> Palette.Amber
                    s.headline != null -> Palette.Green
                    else -> Palette.Cyan
                }
                Canvas(Modifier.size(240.dp)) {
                    val r = size.minDimension / 2
                    if (s.running) for (k in 0 until 3) {
                        val f = (wave + k / 3f) % 1f
                        drawCircle(color.copy(alpha = (1 - f) * 0.5f), r * (0.55f + 0.45f * f), style = Stroke(2f))
                    } else drawCircle(color.copy(alpha = 0.25f), r * 0.95f, style = Stroke(1.5f))
                }
                Box(
                    Modifier.size(150.dp).clip(CircleShape).background(Brush.radialGradient(listOf(color.copy(alpha = 0.25f), Palette.Void)))
                        .border(2.dp, color, CircleShape).clickable(enabled = !s.running) { actions.runScan() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (s.running) "Scanning…" else if (s.headline == null) "Scan" else "Scan again", color = color, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        item {
            Text(s.headline ?: "Looks for known stalkerware, hidden apps, apps that can read your screen or messages, and apps that upload with the screen off.",
                color = if (s.headline != null) Palette.Text else Palette.Muted, fontSize = if (s.headline != null) 18.sp else 14.sp,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontWeight = if (s.headline != null) FontWeight.SemiBold else FontWeight.Normal)
            s.lastScanText?.let { Text(it, style = Type.Mono, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) }
        }
        if (s.findings.isNotEmpty()) item { SectionLabel("Findings") }
        items(s.findings, key = { it.pkg }) { f ->
            val c = Palette.severity(f.severity)
            GlassCard(Modifier.fillMaxWidth().padding(vertical = 5.dp), accent = c, onClick = { actions.openApp(f.pkg) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(f.pkg, f.label, 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(f.label, color = Palette.Text, fontWeight = FontWeight.SemiBold)
                        Text(f.pkg, style = Type.Mono.copy(fontSize = 11.sp))
                    }
                }
                for (r in f.reasons) Text("• $r", color = c.copy(alpha = 0.9f), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (s.findings.isNotEmpty()) item {
            Text("If someone may have put spyware on your phone, removing it can alert them. If you feel unsafe, talk to someone you trust or a local helpline before you act.",
                color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

/** The shareable card, drawn the same way as the image that gets shared. */
@Composable
fun ReceiptScreen(s: ReceiptState, actions: UiActions, onBack: () -> Unit, contentPadding: PaddingValues) {
    val r = s.receipt
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { BackRow("Receipt", onBack) }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("‹ Day before", color = Palette.Cyan, modifier = Modifier.clickable { actions.previousDay() }.padding(6.dp))
                Text(r?.dateLabel ?: "", color = Palette.Text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text("Next day ›", color = Palette.Cyan, modifier = Modifier.clickable { actions.nextDay() }.padding(6.dp))
            }
        }
        if (r == null) {
            item { Text("Building the receipt…", color = Palette.Muted) }
        } else item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                    .background(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0xFF0B1820), Palette.Void)))
                    .border(1.dp, Brush.verticalGradient(listOf(Palette.Cyan.copy(alpha = 0.6f), Palette.Magenta.copy(alpha = 0.3f))), RoundedCornerShape(26.dp))
                    .padding(22.dp),
            ) {
                Text("MY PHONE'S DAY · ${r.dateLabel.uppercase()}", style = Type.Label.copy(color = Palette.Cyan))
                Text(r.headline, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp, modifier = Modifier.padding(vertical = 12.dp))
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Big(r.connections.toString(), "connections")
                    Big(r.trackerConnections.toString(), "to trackers", Palette.Amber)
                    Big(r.blocked.toString(), "blocked", Palette.Grey)
                }
                Spacer(Modifier.size(14.dp))
                if (r.topCompanies.isNotEmpty()) KeyValue("Most contacted", r.topCompanies.take(3).joinToString(", ") { it.name })
                if (r.topCountries.isNotEmpty()) KeyValue("Top countries", r.topCountries.take(3).joinToString(", ") { it.name })
                r.topTrackerApp?.let { KeyValue("Most tracked app", "${it.name} (${it.value})", Palette.Amber) }
                if (r.nightConnections > 0) KeyValue("Night, screen off", "${r.nightConnections} connections", Palette.Magenta)
                KeyValue("Mobile data", Format.bytes(r.mobileBytes) + (r.money?.let { " · " + Format.money(r.mobileCost, it) } ?: ""))
                if (r.free5gBytes > 0) KeyValue("On 5G, not counted", Format.bytes(r.free5gBytes))
                if (r.roamingBytes > 0) KeyValue("Roaming", Format.bytes(r.roamingBytes))
                if (r.hotspotWifiBytes > 0) KeyValue("Hotspot Wi-Fi", Format.bytes(r.hotspotWifiBytes))
                KeyValue("Privacy score", "${r.phoneScore}/100", Palette.grade(gradeOf(r.phoneScore)))
                Text("Made with Tracker Map", style = Type.Mono.copy(color = Palette.Faint), modifier = Modifier.padding(top = 14.dp))
            }
        }
        item {
            Row(Modifier.padding(top = 16.dp)) { ActionButton("Share", filled = true, modifier = Modifier.fillMaxWidth()) { actions.shareReceipt() } }
        }
        s.weeklySummary?.let { w ->
            item { SectionLabel("Your last 7 days") }
            item {
                GlassCard(Modifier.fillMaxWidth(), accent = Palette.Cyan) {
                    for (line in w.lines()) Text(line, color = Palette.Text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 3.dp))
                    ActionButton("Share my week", modifier = Modifier.padding(top = 10.dp)) { actions.shareWeek() }
                }
            }
        }
    }
}

@Composable
private fun Big(n: String, label: String, color: androidx.compose.ui.graphics.Color = Palette.Text) {
    Column { Text(n, style = Type.Number.copy(color = color)); Text(label, style = Type.Label) }
}
